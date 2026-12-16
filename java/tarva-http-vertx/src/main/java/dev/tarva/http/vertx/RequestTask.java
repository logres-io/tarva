package dev.tarva.http.vertx;

import dev.tarva.http.Request;
import dev.tarva.http.Response;
import io.vertx.core.Context;
import io.vertx.core.Handler;
import io.vertx.core.http.HttpServerRequest;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// One request's trip across threads, as a single object: it is the task the virtual thread
/// runs, and then the task the event loop runs to write the response. One allocation instead of
/// a closure per hop.
final class RequestTask implements Runnable, Handler<Void>, Consumer<Runnable> {

  private final VertxHttpServer server;
  private final HttpServerRequest raw;
  private final Request request;
  private final Context loop;
  // Written on the virtual thread, read on the event loop after runOnContext hands over.
  private @Nullable Response response;
  private @Nullable Runnable terminator;

  RequestTask(VertxHttpServer server, HttpServerRequest raw, Request request, Context loop) {
    this.server = server;
    this.raw = raw;
    this.request = request;
    this.loop = loop;
  }

  @Override
  public void accept(Runnable terminator) {
    this.terminator = terminator;
  }

  /// On the request's virtual thread: run the application, then hand back to the event loop.
  /// The thread ends here; it does not wait for the write.
  @Override
  public void run() {
    response = server.handle(request, this);
    loop.runOnContext(this);
  }

  /// On the event loop: write the response, then run any terminable middleware after flush.
  @Override
  public void handle(Void ignored) {
    server.write(raw, response, terminator);
  }
}
