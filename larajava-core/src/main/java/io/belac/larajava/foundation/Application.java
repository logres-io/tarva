package io.belac.larajava.foundation;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Config;
import io.belac.larajava.config.Env;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Header;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.routing.MethodNotAllowed;
import io.belac.larajava.routing.RouteFound;
import io.belac.larajava.routing.RouteMatch;
import io.belac.larajava.routing.RouteNotFound;
import io.belac.larajava.routing.RouteTable;
import io.belac.larajava.routing.UrlGenerator;
import io.belac.larajava.server.HttpServer;
import io.belac.larajava.server.HttpServerFactory;
import io.belac.larajava.server.RequestDispatcher;
import io.belac.larajava.server.ServerConfig;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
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
  private final ScopedValue.Carrier carrier;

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
    this.closers = closers;
    this.serverFactory = serverFactory;
    this.debug = config.debug();
    this.logRequests = config.bool("log.requests", false);
    this.pipeline = RouteTable.compose(global, this::dispatch, boundary);
    this.publicPath = publicPath(config);
    this.publicFiles = PublicFiles.of(publicPath);
    ScopedValue.Carrier c = ScopedValue.where(Current.APP, this);
    for (ServiceBinding<?> s : services) {
      c = s.bind(c);
    }
    this.carrier = c;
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
  /// runs the route's middleware and handler, and renders any exception.
  @Override
  public Response handle(Request request) {
    long started = System.nanoTime();
    String id = requestId(request);
    Response response;
    try {
      response = carrier.where(Current.REQUEST, new RequestScope(request, id))
          .call(() -> pipeline.handle(request));
    } catch (Exception e) {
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
    return response;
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
          "no HTTP server: add larajava-http-vertx and call withServer(VertxHttpServer.factory())");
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

  /// Runs the services' close hooks, newest first, then stops the thread pools.
  @Override
  public void close() {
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
