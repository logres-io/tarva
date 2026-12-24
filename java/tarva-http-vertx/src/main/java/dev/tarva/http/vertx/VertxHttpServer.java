package dev.tarva.http.vertx;

import dev.tarva.broadcast.BroadcastManager;
import dev.tarva.foundation.Application;
import dev.tarva.http.ByteChunksBody;
import dev.tarva.http.BytesBody;
import dev.tarva.http.EmptyBody;
import dev.tarva.http.FileBody;
import dev.tarva.http.Header;
import dev.tarva.http.StreamBody;
import dev.tarva.http.ViewBody;
import dev.tarva.http.Headers;
import dev.tarva.http.HeadersBuilder;
import dev.tarva.http.Method;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.server.HttpServer;
import dev.tarva.server.HttpServerFactory;
import dev.tarva.server.RequestDispatcher;
import dev.tarva.server.ServerConfig;
import io.netty.buffer.Unpooled;
import io.vertx.core.Context;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.file.FileSystemOptions;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.internal.VertxInternal;
import io.vertx.core.internal.buffer.BufferInternal;
import io.vertx.core.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// The HTTP server on Vert.x 5, threaded for low memory and few thread hand-offs:
///
/// - A Vert.x event loop (a platform thread) does all socket I/O and HTTP framing for the
///   connections it is given, and gathers each request's body. There are **two** loops on a
///   machine with four or more cores and **one** on a smaller one; `HTTP_EVENT_LOOPS` says
///   otherwise.
/// - Each request then runs on **one** virtual thread from the app's I/O executor.
/// - The response goes back to the loop with `runOnContext`; the virtual thread does not wait
///   for the write, so it ends at once.
///
/// That is two hand-offs per request, the fewest the stock JDK scheduler allows; see
/// `docs/performance.md` for running virtual threads on the event loop itself. Vert.x's own worker and
/// internal blocking pools are cut to one thread each, since nothing here uses them.
public final class VertxHttpServer implements HttpServer {

  private static final Logger LOG = LoggerFactory.getLogger(VertxHttpServer.class);

  /// The request line and headers together. Room for a large bearer token.
  static final int MAX_HEADER_BYTES = 32 * 1024;

  private static final byte[] NO_BODY = new byte[0];
  private static final byte[] DRAINING =
      "{\"message\":\"The server is shutting down.\"}"
          .getBytes(StandardCharsets.UTF_8);
  private static final byte[] TOO_LARGE =
      "{\"message\":\"Payload Too Large\"}"
          .getBytes(StandardCharsets.UTF_8);
  private static final byte[] BAD_REQUEST =
      "{\"message\":\"Bad Request\"}".getBytes(StandardCharsets.UTF_8);
  private static final byte[] INTERNAL =
      "{\"message\":\"Server Error\"}".getBytes(StandardCharsets.UTF_8);

  static {
    if (System.getProperty("vertx.logger-delegate-factory-class-name") == null) {
      System.setProperty(
          "vertx.logger-delegate-factory-class-name", "io.vertx.core.logging.SLF4JLogDelegateFactory");
    }
  }

  private final RequestDispatcher app;
  private final ServerConfig config;
  private final Vertx vertx;
  private final io.vertx.core.http.HttpServer server;
  /// One more server per extra event loop, all on the same port; Vert.x shares the connections
  /// out between them.
  private final List<io.vertx.core.http.HttpServer> more = new java.util.ArrayList<>();
  private final AtomicBoolean draining = new AtomicBoolean();
  private final AtomicInteger inFlight = new AtomicInteger();
  private final int port;

  private VertxHttpServer(RequestDispatcher app, ServerConfig config) {
    this.app = app;
    this.config = config;
    this.vertx =
        IoTransport.vertx(
            new VertxOptions()
                .setEventLoopPoolSize(config.eventLoops())
                .setWorkerPoolSize(1)
                .setInternalBlockingPoolSize(1)
                .setFileSystemOptions(
                    new FileSystemOptions()
                        .setFileCachingEnabled(false)
                        .setClassPathResolvingEnabled(false)),
            config.transport());
    HttpServerOptions options =
        new HttpServerOptions()
            .setHost(config.host())
            .setPort(listenPort(config))
            .setMaxHeaderSize(MAX_HEADER_BYTES)
            .setHttp2ClearTextEnabled(false)
            .setCompressionSupported(false)
            .setIdleTimeout((int) Math.min(Integer.MAX_VALUE, config.idleTimeout().toMillis()))
            .setIdleTimeoutUnit(TimeUnit.MILLISECONDS);
    this.server = vertx.createHttpServer(options);
    ReverbWebSocket reverb = resolveReverb(app);
    server.invalidRequestHandler(VertxHttpServer::rejectMalformed);
    server.requestHandler(this::onRequest);
    if (reverb != null) {
      server.webSocketHandler(ws -> reverb.handle(ws, vertx.getOrCreateContext()));
    }
    try {
      server.listen().toCompletionStage().toCompletableFuture().get(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      closeVertx();
      throw new IllegalStateException("interrupted while starting the HTTP server", e);
    } catch (ExecutionException | TimeoutException e) {
      closeVertx();
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      throw new IllegalStateException(
          "cannot listen on " + config.host() + ":" + config.port() + ": " + cause.getMessage(),
          cause);
    }
    this.port = server.actualPort();
    for (int loop = 1; loop < config.eventLoops(); loop++) {
      // A server belongs to the event loop it starts listening on. Listening from this thread
      // again would reuse the first one's, so each extra server listens from a new context,
      // and a new context takes the next loop.
      io.vertx.core.http.HttpServer another =
          vertx.createHttpServer(new HttpServerOptions(options));
      another.invalidRequestHandler(VertxHttpServer::rejectMalformed);
      another.requestHandler(this::onRequest);
      if (reverb != null) {
        another.webSocketHandler(ws -> reverb.handle(ws, vertx.getOrCreateContext()));
      }
      CompletableFuture<Void> listening = new CompletableFuture<>();
      ((VertxInternal) vertx)
          .createEventLoopContext()
          .runOnContext(
              ignored ->
                  another
                      .listen()
                      .onSuccess(listened -> listening.complete(null))
                      .onFailure(listening::completeExceptionally));
      try {
        listening.get(30, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        closeVertx();
        throw new IllegalStateException("interrupted while starting the HTTP server", e);
      } catch (ExecutionException | TimeoutException e) {
        closeVertx();
        throw new IllegalStateException("cannot start event loop " + (loop + 1), e);
      }
      more.add(another);
    }
    LOG.atInfo()
        .setMessage("http server listening")
        .addKeyValue("addr", config.host() + ":" + port)
        .addKeyValue("event_loops", config.eventLoops())
        .log();
  }

  /// Vert.x shares one listening socket between servers that ask for the same port, but never
  /// port 0. So several loops on "any free port" (tests, mostly) find a free one first.
  private static int listenPort(ServerConfig config) {
    if (config.port() != 0 || config.eventLoops() == 1) {
      return config.port();
    }
    try (java.net.ServerSocket free = new java.net.ServerSocket(0)) {
      return free.getLocalPort();
    } catch (java.io.IOException e) {
      throw new IllegalStateException("cannot find a free port: " + e.getMessage(), e);
    }
  }

  private static @Nullable ReverbWebSocket resolveReverb(RequestDispatcher dispatcher) {
    if (!(dispatcher instanceof Application application)) {
      return null;
    }
    BroadcastManager[] holder = new BroadcastManager[1];
    application.run(() -> {
      if (BroadcastManager.KEY.isBound()) {
        holder[0] = BroadcastManager.KEY.get();
      }
    });
    return holder[0] == null ? null : new ReverbWebSocket(holder[0]);
  }

  /// The factory to pass to `withServer`.
  public static HttpServerFactory factory() {
    return VertxHttpServer::new;
  }

  @Override
  public int port() {
    return port;
  }

  // ---- on the event loop -------------------------------------------------------------------

  private void onRequest(HttpServerRequest req) {
    if (draining.get()) {
      writeRaw(req, 503, DRAINING, true);
      return;
    }
    long declared = contentLength(req.getHeader("Content-Length"));
    if (declared > config.maxBodyBytes()) {
      writeRaw(req, 413, TOO_LARGE, true);
      return;
    }
    Method method = Method.parse(req.method().name());
    if (method == null) {
      req.response()
          .putHeader("Allow", "DELETE, GET, HEAD, OPTIONS, PATCH, POST, PUT");
      writeRaw(req, 405, "{\"message\":\"Method Not Allowed\"}"
          .getBytes(StandardCharsets.UTF_8), false);
      return;
    }
    HeadersBuilder hb = Headers.builder(req.headers().size());
    for (Map.Entry<String, String> e : req.headers()) {
      hb.add(e.getKey(), e.getValue());
    }
    Headers headers = hb.build();
    String uri = req.uri();
    String remote = remoteAddress(req);
    Context loop = vertx.getOrCreateContext();
    if (declared == 0 || (declared < 0 && req.getHeader("Transfer-Encoding") == null)) {
      // No body is coming: skip the collector and start the request's thread now.
      dispatch(req, Request.of(method, uri, headers, NO_BODY, remote), loop);
      return;
    }
    BodyCollector body = new BodyCollector(config.maxBodyBytes(), declared);
    req.handler(
        chunk -> {
          if (!body.add(chunk)) {
            writeRaw(req, 413, TOO_LARGE, true);
          }
        });
    req.exceptionHandler(
        e -> LOG.atDebug().setMessage("request stream failed").setCause(e).log());
    req.endHandler(
        ignored -> {
          if (body.tooLarge()) {
            return;
          }
          Request request = Request.of(method, uri, headers, body.bytes(), remote);
          dispatch(req, request, loop);
        });
  }

  /// First hand-off: event loop to a new virtual thread. Started directly rather than through
  /// an executor, which would add its own bookkeeping per request.
  private void dispatch(HttpServerRequest req, Request request, Context loop) {
    inFlight.incrementAndGet();
    Thread.startVirtualThread(new RequestTask(this, req, request, loop));
  }

  /// Runs the application on the request's virtual thread. Null means it crashed outside its
  /// own error handling, which the write turns into a bare 500.
  @Nullable Response handle(Request request, Consumer<Runnable> onTerminate) {
    try {
      return app.handle(request, onTerminate);
    } catch (Throwable t) {
      LOG.atError().setMessage("request crashed").setCause(t).log();
      return null;
    } finally {
      inFlight.decrementAndGet();
    }
  }

  /// Second hand-off, back on the event loop: write the response. The body array is wrapped,
  /// not copied. Any terminable middleware runs on a virtual thread after the response finishes.
  void write(HttpServerRequest req, @Nullable Response out, @Nullable Runnable terminator) {
    if (out == null) {
      writeRaw(req, 500, INTERNAL, false);
      if (terminator != null) {
        runTerminator(terminator);
      }
      return;
    }
    HttpServerResponse resp = req.response();
    if (resp.ended() || resp.closed()) {
      if (terminator != null) {
        runTerminator(terminator);
      }
      return;
    }
    resp.setStatusCode(out.status());
    List<Header> headers = out.headers();
    for (int i = 0, n = headers.size(); i < n; i++) {
      Header h = headers.get(i);
      resp.headers().add(h.name(), h.value());
    }
    switch (out.body()) {
      case BytesBody b -> {
        if (out.header("Content-Length") == null) {
          resp.putHeader("Content-Length", Integer.toString(b.length()));
        }
        finishWrite(
            resp.end(BufferInternal.buffer(Unpooled.wrappedBuffer(b.content()))), terminator);
      }
      case ByteChunksBody c -> {
        if (out.header("Content-Length") == null) {
          resp.putHeader("Content-Length", Integer.toString(c.length()));
        }
        byte[][] chunks = c.chunks();
        Future<Void> done;
        if (chunks.length == 1) {
          done = resp.end(BufferInternal.buffer(Unpooled.wrappedBuffer(chunks[0], 0, c.lastLength())));
        } else {
          io.netty.buffer.ByteBuf[] slices = new io.netty.buffer.ByteBuf[chunks.length];
          int last = chunks.length - 1;
          for (int i = 0; i < last; i++) {
            slices[i] = Unpooled.wrappedBuffer(chunks[i]);
          }
          slices[last] = Unpooled.wrappedBuffer(chunks[last], 0, c.lastLength());
          done = resp.end(BufferInternal.buffer(Unpooled.wrappedBuffer(slices)));
        }
        finishWrite(done, terminator);
      }
      case ViewBody v -> {
        if (out.header("Content-Length") == null) {
          resp.putHeader("Content-Length", Integer.toString(v.length()));
        }
        finishWrite(
            resp.end(BufferInternal.buffer(Unpooled.wrappedBuffer(v.content()))), terminator);
      }
      case EmptyBody e -> {
        if (out.header("Content-Length") == null && out.status() != 204 && out.status() != 304) {
          resp.putHeader("Content-Length", "0");
        }
        finishWrite(resp.end(), terminator);
      }
      case FileBody f -> {
        if (out.header("Content-Length") == null) {
          resp.putHeader("Content-Length", Long.toString(f.size()));
        }
        finishWrite(resp.sendFile(f.path().toAbsolutePath().toString(), f.offset(), f.size()), terminator);
      }
      case StreamBody s -> {
        resp.setChunked(true);
        Context loop = vertx.getOrCreateContext();
        inFlight.incrementAndGet();
        Thread.startVirtualThread(() -> {
          try {
            try (VertxChunkedOutputStream streamOut = new VertxChunkedOutputStream(resp, loop)) {
              s.writer().write(streamOut);
            } catch (Throwable t) {
              LOG.atDebug().setMessage("streaming response ended with error").setCause(t).log();
            }
            if (terminator != null) {
              try {
                terminator.run();
              } catch (Throwable t) {
                LOG.atError().setMessage("middleware terminate crashed").setCause(t).log();
              }
            }
          } finally {
            inFlight.decrementAndGet();
          }
        });
      }
    }
  }

  private void finishWrite(Future<Void> writeFuture, @Nullable Runnable terminator) {
    if (terminator == null) {
      return;
    }
    inFlight.incrementAndGet();
    writeFuture.onComplete(ignored -> runTerminatorTracked(terminator));
  }

  private void runTerminator(Runnable terminator) {
    inFlight.incrementAndGet();
    runTerminatorTracked(terminator);
  }

  private void runTerminatorTracked(Runnable terminator) {
    Thread.startVirtualThread(() -> {
      try {
        terminator.run();
      } catch (Throwable t) {
        LOG.atError().setMessage("middleware terminate crashed").setCause(t).log();
      } finally {
        inFlight.decrementAndGet();
      }
    });
  }

  private static void writeRaw(HttpServerRequest req, int status, byte[] json, boolean close) {
    HttpServerResponse resp = req.response();
    if (resp.ended() || resp.closed()) {
      return;
    }
    resp.setStatusCode(status)
        .putHeader("Content-Type", "application/json")
        .putHeader("X-Content-Type-Options", "nosniff")
        .putHeader("Content-Length", Integer.toString(json.length));
    if (close) {
      resp.putHeader("Connection", "close");
    }
    resp.end(Buffer.buffer(json))
        .onComplete(
            ignored -> {
              if (close) {
                req.connection().close();
              }
            });
  }

  private static void rejectMalformed(HttpServerRequest req) {
    writeRaw(req, 400, BAD_REQUEST, true);
  }

  private static long contentLength(@Nullable String header) {
    if (header == null || header.isEmpty()) {
      return -1;
    }
    try {
      return Long.parseLong(header.strip());
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  private static @Nullable String remoteAddress(HttpServerRequest req) {
    SocketAddress a = req.remoteAddress();
    return a == null ? null : a.hostAddress();
  }

  // ---- shutdown ------------------------------------------------------------------------------

  /// New requests get 503; requests in flight get up to the shutdown grace to finish.
  @Override
  public void close() {
    if (!draining.compareAndSet(false, true)) {
      return;
    }
    Duration grace = config.shutdownGrace();
    long deadline = System.nanoTime() + grace.toNanos();
    var shutdown = server.shutdown(grace);
    for (io.vertx.core.http.HttpServer another : more) {
      another.shutdown(grace);
    }
    while (inFlight.get() > 0 && System.nanoTime() < deadline) {
      LockSupport.parkNanos(5_000_000L);
    }
    if (inFlight.get() > 0) {
      LOG.atWarn()
          .setMessage("requests still running after the shutdown grace")
          .addKeyValue("count", inFlight.get())
          .log();
    }
    try {
      shutdown.toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException e) {
      LOG.atWarn().setMessage("http server shutdown failed").setCause(e).log();
    }
    closeVertx();
    LOG.atInfo().setMessage("http server stopped").log();
  }

  private void closeVertx() {
    try {
      vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException e) {
      LOG.atWarn().setMessage("closing vert.x failed").setCause(e).log();
    }
  }
}
