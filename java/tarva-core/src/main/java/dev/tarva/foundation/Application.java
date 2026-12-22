package dev.tarva.foundation;

import dev.tarva.concurrent.Threads;
import dev.tarva.config.Config;
import dev.tarva.config.Env;
import dev.tarva.http.Handler;
import dev.tarva.http.Header;
import dev.tarva.http.HttpException;
import dev.tarva.http.Method;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.routing.MethodNotAllowed;
import dev.tarva.routing.RouteFound;
import dev.tarva.routing.RouteMatch;
import dev.tarva.routing.RouteNotFound;
import dev.tarva.routing.RouteTable;
import dev.tarva.routing.UrlGenerator;
import dev.tarva.server.HttpServer;
import dev.tarva.server.HttpServerFactory;
import dev.tarva.server.RequestDispatcher;
import dev.tarva.server.ServerConfig;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// A booted application: config, services, routes, middleware and threads, ready to serve.
///
/// ```java
/// Application app = Application.configure()
///     .withServices(Services.KEY, Services::boot)
///     .withMiddleware(m -> m.alias("auth", new Authenticate()))
///     .withRouting(Web::routes)
///     .withServer(VertxHttpServer.factory())
///     .build();
/// ```
///
/// [#handle(Request)] never throws; tests call it directly, servers call it on a virtual thread.
public final class Application implements RequestDispatcher, AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(Application.class);

  /// When bound to `true` (via `TestClient.withoutExceptionHandling()`), unhandled exceptions
  /// propagate directly out of [#handle(Request)] instead of being rendered as HTTP error pages.
  public static final ScopedValue<Boolean> PROPAGATE_EXCEPTIONS = ScopedValue.newInstance();

  private final Config config;
  private final InstantSource clock;
  private final Threads threads;
  private final RouteTable routes;
  private final ErrorBoundary boundary;
  private final List<Runnable> closers;
  private final @Nullable HttpServerFactory serverFactory;
  private final boolean debug;
  private final boolean logRequests;
  private final Handler pipeline;
  private final Path publicPath;
  private final @Nullable PublicFiles publicFiles;
  private final List<ServiceBinding<?>> serviceBindings;
  private final AtomicBoolean closed = new AtomicBoolean();
  private final ReentrantLock swapLock = new ReentrantLock();
  private volatile ScopedValue.Carrier carrier;

  Application(
      Config config,
      InstantSource clock,
      Threads threads,
      RouteTable routes,
      List<Middleware> global,
      List<ServiceBinding<?>> services,
      ErrorBoundary boundary,
      @Nullable HttpServerFactory serverFactory,
      List<Runnable> closers) {
    this.config = config;
    this.clock = clock;
    this.threads = threads;
    this.routes = routes;
    this.boundary = boundary;
    this.closers = new CopyOnWriteArrayList<>(closers);
    this.serverFactory = serverFactory;
    this.debug = config.debug();
    this.logRequests = config.bool("log.requests", false);
    this.pipeline = RouteTable.compose(global, this::dispatch, boundary);
    this.publicPath = publicPath(config);
    this.publicFiles = PublicFiles.of(publicPath);
    this.serviceBindings = new ArrayList<>(services);
    this.carrier = buildCarrier(this.serviceBindings);
  }

  /// Temporarily replaces (or adds) the service bound to `key` for testing, restoring the previous
  /// binding when the returned [ServiceSwap] is closed.
  public <S> ServiceSwap swap(ServiceKey<S> key, S replacement) {
    swapLock.lock();
    try {
      int existingIndex = -1;
      ServiceBinding<?> previous = null;
      for (int i = 0; i < serviceBindings.size(); i++) {
        if (serviceBindings.get(i).key() == key) {
          existingIndex = i;
          previous = serviceBindings.get(i);
          break;
        }
      }
      ServiceBinding<S> nextBinding = new ServiceBinding<>(key, replacement);
      if (existingIndex >= 0) {
        serviceBindings.set(existingIndex, nextBinding);
      } else {
        serviceBindings.add(nextBinding);
      }
      this.carrier = buildCarrier(serviceBindings);
      ServiceBinding<?> toRestore = previous;
      return new ServiceSwap(
          () -> {
            swapLock.lock();
            try {
              if (toRestore != null) {
                for (int i = 0; i < serviceBindings.size(); i++) {
                  if (serviceBindings.get(i).key() == key) {
                    serviceBindings.set(i, toRestore);
                    break;
                  }
                }
              } else {
                serviceBindings.removeIf(b -> b.key() == key);
              }
              this.carrier = buildCarrier(serviceBindings);
            } finally {
              swapLock.unlock();
            }
          });
    } finally {
      swapLock.unlock();
    }
  }

  private ScopedValue.Carrier buildCarrier(List<ServiceBinding<?>> list) {
    ScopedValue.Carrier c = ScopedValue.where(Current.APP, this);
    for (ServiceBinding<?> s : list) {
      c = s.bind(c);
    }
    return c;
  }

  /// Starts configuring an app from `.env` in the working directory and the process environment.
  public static ApplicationBuilder configure() {
    return configure(Env.load(Path.of("").toAbsolutePath()));
  }

  /// Starts configuring an app from a given environment.
  public static ApplicationBuilder configure(Env env) {
    return new ApplicationBuilder(new Config(env));
  }

  /// Serves one request: binds the app, services and request, runs global middleware, routes,
  /// runs the route's middleware and handler, renders any exception, and runs any terminable
  /// middleware hooks after the response is produced.
  @Override
  public Response handle(Request request) {
    return handleInternal(request, null);
  }

  @Override
  public Response handle(Request request, Consumer<Runnable> onTerminate) {
    return handleInternal(request, onTerminate);
  }

  private Response handleInternal(Request request, @Nullable Consumer<Runnable> onTerminate) {
    long started = System.nanoTime();
    String id = requestId(request);
    RequestScope scope = new RequestScope(request, id);
    Response response;
    try {
      response = carrier.where(Current.REQUEST, scope)
          .call(() -> pipeline.handle(request));
    } catch (Exception e) {
      if (PROPAGATE_EXCEPTIONS.isBound() && Boolean.TRUE.equals(PROPAGATE_EXCEPTIONS.get())) {
        if (e instanceof RuntimeException re) {
          throw re;
        }
        throw new RuntimeException(e);
      }
      response = boundary.render(request, e);
    }
    response = response.withHeader("X-Request-Id", id);
    if (request.method() == Method.HEAD) {
      if (response.header("Content-Length") == null) {
        response = response.withHeader(
            "Content-Length", Integer.toString(response.body().length()));
      }
      response = response.withoutBody();
    }
    if (logRequests) {
      LOG.atInfo()
          .setMessage("request handled")
          .addKeyValue("method", request.method())
          .addKeyValue("path", request.path())
          .addKeyValue("status", response.status())
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000.0)
          .addKeyValue("request_id", id)
          .log();
    }
    List<Middleware> terminables = scope.terminables();
    if (terminables != null) {
      Response finalResponse = response;
      if (onTerminate != null) {
        onTerminate.accept(() -> runTerminables(terminables, scope, finalResponse));
      } else {
        runTerminables(terminables, scope, finalResponse);
      }
    }
    return response;
  }

  private void runTerminables(
      List<Middleware> terminables, RequestScope scope, Response response) {
    Request finalRequest = scope.request();
    carrier.where(Current.REQUEST, scope).run(() -> {
      for (int i = 0; i < terminables.size(); i++) {
        try {
          terminables.get(i).terminate(finalRequest, response);
        } catch (Exception e) {
          boundary.report(finalRequest, e);
        }
      }
    });
  }

  private Response dispatch(Request request) throws Exception {
    RouteMatch match = routes.match(request.method(), request.path());
    return switch (match) {
      case RouteFound found -> {
        if (found.params().isEmpty() && found.route().name() == null) {
          yield found.handler().handle(request);
        }
        Request routed = request.withRoute(found.route().name(), found.params());
        Current.REQUEST.get().routed(routed);
        yield found.handler().handle(routed);
      }
      case MethodNotAllowed notAllowed -> {
        // A file is served even where another method has a route, as a web server in front
        // of the application would.
        Response file = publicFile(request);
        if (file != null) {
          yield file;
        }
        throw new HttpException(
            405, "Method Not Allowed", List.of(new Header("Allow", notAllowed.allowHeader())));
      }
      case RouteNotFound notFound -> {
        Response file = publicFile(request);
        if (file != null) {
          yield file;
        }
        if (request.method() == Method.GET || request.method() == Method.HEAD) {
          Handler fallback = routes.fallback(request.path());
          if (fallback != null) {
            yield fallback.handle(request);
          }
        }
        throw HttpException.notFound();
      }
    };
  }

  /// The public file a `GET` or `HEAD` request names, or null.
  private @Nullable Response publicFile(Request request) {
    PublicFiles files = publicFiles;
    if (files == null || (request.method() != Method.GET && request.method() != Method.HEAD)) {
      return null;
    }
    return files.serve(request);
  }

  /// Keeps a client's `X-Request-Id` when it is short and plain, otherwise makes one.
  private static String requestId(Request request) {
    String given = request.header("X-Request-Id");
    if (given != null && given.length() <= 64 && !given.isEmpty()) {
      boolean plain = true;
      for (int i = 0; i < given.length() && plain; i++) {
        char c = given.charAt(i);
        plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
            || c == '-' || c == '_' || c == '.';
      }
      if (plain) {
        return given;
      }
    }
    return Long.toHexString(ThreadLocalRandom.current().nextLong() | Long.MIN_VALUE);
  }

  /// Runs work with the application and services bound: for commands, jobs and tests.
  public <T> T call(Callable<T> work) throws Exception {
    return carrier.call(work::call);
  }

  /// [#call] for work with no result.
  public void run(Runnable work) {
    try {
      carrier.call(
          () -> {
            work.run();
            return null;
          });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /// Runs `work` asynchronously on a virtual thread with this application and all services bound.
  public void background(Runnable work) {
    threads.io().execute(() -> run(work));
  }

  /// Starts the HTTP server with settings from config.
  public HttpServer serve() {
    return serve(ServerConfig.from(config));
  }

  /// Starts the HTTP server with given settings.
  public HttpServer serve(ServerConfig serverConfig) {
    HttpServerFactory factory = serverFactory;
    if (factory == null) {
      throw new IllegalStateException(
          "no HTTP server: add tarva-http-vertx and call withServer(VertxHttpServer.factory())");
    }
    return factory.start(this, serverConfig);
  }

  ScopedValue.Carrier carrier() {
    return carrier;
  }

  public Config config() {
    return config;
  }

  /// The directory whose files are served as they are, and where Vite puts its build:
  /// `APP_PUBLIC_DIR`, or `public` under the working directory.
  public Path publicPath() {
    return publicPath;
  }

  /// The public directory a configuration names.
  public static Path publicPath(Config config) {
    return Path.of(config.string("app.public-dir", "public"));
  }

  public InstantSource clock() {
    return clock;
  }

  @Override
  public Threads threads() {
    return threads;
  }

  public RouteTable routes() {
    return routes;
  }

  public UrlGenerator urls() {
    return routes.urls();
  }

  public String name() {
    return config.appName();
  }

  public String environment() {
    return config.environment();
  }

  public boolean debug() {
    return debug;
  }

  /// Registers work to run when the application closes, after it is built: for workers started
  /// against a running app, such as an in-process `ScheduleWorker`. Hooks run newest first,
  /// before the services' own close hooks and before the thread pools stop.
  public void onClose(Runnable hook) {
    closers.add(hook);
  }

  /// Runs the close hooks, newest first, then stops the thread pools. Only the first call does
  /// anything, so an app that `serve` closed at shutdown can also be in a try-with-resources block.
  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    for (int i = closers.size() - 1; i >= 0; i--) {
      try {
        closers.get(i).run();
      } catch (RuntimeException e) {
        LOG.atWarn().setMessage("a close hook failed").setCause(e).log();
      }
    }
    threads.close();
  }
}
