package dev.tarva.routing;

import dev.tarva.foundation.Current;
import dev.tarva.http.Handler;
import dev.tarva.http.HttpException;
import dev.tarva.http.Method;
import dev.tarva.http.Middleware;
import dev.tarva.http.PathParams;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// The compiled routes. Immutable and safe to share between threads.
///
/// Literal paths are found with one map lookup per method. Paths with parameters are tried in
/// declaration order; the request path is split once per lookup.
public final class RouteTable {

  private final Map<Method, Map<String, RouteFound>> literal = new EnumMap<>(Method.class);
  private final Map<Method, List<CompiledRoute>> dynamic = new EnumMap<>(Method.class);
  private final Map<String, CompiledRoute> named;
  private final List<Route> routes;
  private final List<FallbackRoute> fallbacks;
  private final UrlGenerator urls;

  private RouteTable(List<CompiledRoute> compiled, List<FallbackRoute> fallbacks) {
    Map<String, CompiledRoute> byName = new LinkedHashMap<>();
    Set<String> shapes = new HashSet<>();
    List<Route> list = new ArrayList<>(compiled.size());
    for (CompiledRoute c : compiled) {
      for (Method m : c.route().methods()) {
        if (!shapes.add(m + " " + c.pattern().shape())) {
          throw new IllegalStateException("route " + m + " " + c.route().uri() + " is defined twice");
        }
        if (c.pattern().isStatic()) {
          literal.computeIfAbsent(m, k -> new HashMap<>())
              .put(c.pattern().source(), new RouteFound(c.route(), c.pipeline(), PathParams.none()));
        } else {
          dynamic.computeIfAbsent(m, k -> new ArrayList<>()).add(c);
        }
      }
      String name = c.route().name();
      if (name != null && byName.putIfAbsent(name, c) != null) {
        throw new IllegalStateException("route name '" + name + "' is used twice");
      }
      list.add(c.route());
    }
    this.named = Map.copyOf(byName);
    this.routes = List.copyOf(list);
    this.fallbacks = List.copyOf(fallbacks);
    this.urls = new UrlGenerator(named);
  }

  static RouteTable build(
      List<RouteBuilder> builders,
      List<RouteBuilder> fallbackBuilders,
      MiddlewareRegistry registry,
      UnaryOperator<Handler> boundary) {
    List<CompiledRoute> compiled = new ArrayList<>(builders.size());
    for (RouteBuilder b : builders) {
      String label = b.methods() + " " + b.uri();
      PathPattern pattern = PathPattern.parse(b.uri(), b.constraints());
      List<String> described = new ArrayList<>();
      for (MiddlewareEntry e : b.middlewareEntries()) {
        described.add(e.describe());
      }
      List<Method> methods = new ArrayList<>(EnumSet.copyOf(b.methods()));
      Route route = new Route(methods, pattern.source(), b.routeName(), described);
      compiled.add(new CompiledRoute(route, pattern, pipeline(b, label, registry, boundary)));
    }
    List<FallbackRoute> fallbacks = new ArrayList<>(fallbackBuilders.size());
    Set<String> prefixes = new HashSet<>();
    for (RouteBuilder b : fallbackBuilders) {
      String prefix = PathPattern.normalize(b.uri());
      if (!prefixes.add(prefix)) {
        throw new IllegalStateException("the fallback under " + prefix + " is defined twice");
      }
      fallbacks.add(
          new FallbackRoute(prefix, pipeline(b, "fallback " + prefix, registry, boundary)));
    }
    // The longest prefix first, so `/v2` answers before `/`.
    fallbacks.sort((a, b) -> Integer.compare(b.prefix().length(), a.prefix().length()));
    return new RouteTable(compiled, fallbacks);
  }

  private static Handler pipeline(
      RouteBuilder b, String label, MiddlewareRegistry registry, UnaryOperator<Handler> boundary) {
    List<ResolvedMiddleware> chain = registry.resolveWithNames(
        b.middlewareEntries(),
        b.excludedMiddlewareNames(),
        b.excludedMiddlewareTypes(),
        label);
    Handler target = b.handler();
    long maxBytes = b.maxBodyBytes();
    if (maxBytes >= 0) {
      Handler inner = target;
      target = request -> {
        if (request.body().length > maxBytes) {
          throw new HttpException(413, "Payload Too Large");
        }
        return inner.handle(request);
      };
    }
    Duration timeout = b.timeout();
    if (timeout != null) {
      Handler inner = target;
      long timeoutMs = Math.max(1L, timeout.toMillis());
      target = request -> {
        CompletableFuture<Response> cf = new CompletableFuture<>();
        dev.tarva.foundation.ScopeSnapshot snap =
            dev.tarva.foundation.ScopeSnapshot.capture(true);
        Thread worker = Thread.startVirtualThread(() -> {
          try {
            cf.complete(snap.call(() -> inner.handle(request)));
          } catch (Throwable t) {
            cf.completeExceptionally(t);
          }
        });
        try {
          return cf.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
          worker.interrupt();
          throw new HttpException(504, "Gateway Timeout");
        } catch (ExecutionException e) {
          Throwable cause = e.getCause();
          if (cause instanceof Exception ex) {
            throw ex;
          }
          if (cause instanceof Error err) {
            throw err;
          }
          throw new IllegalStateException(cause);
        }
      };
    }
    return composeResolved(chain, target, boundary);
  }

  /// Wraps a handler in middleware, first in the list outermost. Built once, not per request.
  public static Handler compose(List<Middleware> middleware, Handler handler) {
    return compose(middleware, handler, UnaryOperator.identity());
  }

  /// [#compose(List, Handler)], with `boundary` wrapped around the handler and around each
  /// layer, so an application can turn exceptions into responses at every layer.
  public static Handler compose(
      List<Middleware> middleware, Handler handler, UnaryOperator<Handler> boundary) {
    Handler next = boundary.apply(handler);
    for (int i = middleware.size() - 1; i >= 0; i--) {
      Middleware m = middleware.get(i);
      boolean terminable = isTerminable(m);
      Handler inner = next;
      next = boundary.apply(request -> {
        if (MiddlewareBypass.CURRENT.isBound()
            && MiddlewareBypass.CURRENT.get().matches(m, Set.of())) {
          return inner.handle(request);
        }
        if (terminable) {
          Current.recordTerminable(m);
        }
        return m.handle(request, inner);
      });
    }
    return next;
  }

  private static Handler composeResolved(
      List<ResolvedMiddleware> middleware, Handler handler, UnaryOperator<Handler> boundary) {
    Handler next = boundary.apply(handler);
    for (int i = middleware.size() - 1; i >= 0; i--) {
      ResolvedMiddleware rm = middleware.get(i);
      Middleware m = rm.middleware();
      Set<String> names = rm.names();
      boolean terminable = isTerminable(m);
      Handler inner = next;
      next = boundary.apply(request -> {
        if (MiddlewareBypass.CURRENT.isBound()
            && MiddlewareBypass.CURRENT.get().matches(m, names)) {
          return inner.handle(request);
        }
        if (terminable) {
          Current.recordTerminable(m);
        }
        return m.handle(request, inner);
      });
    }
    return next;
  }

  /// Checks once at pipeline compile time whether `middleware` overrides `terminate`, so
  /// non-terminable middleware (including lambdas) incurs zero per-request tracking overhead.
  private static boolean isTerminable(Middleware middleware) {
    try {
      return middleware
          .getClass()
          .getMethod("terminate", Request.class, Response.class)
          .getDeclaringClass() != Middleware.class;
    } catch (NoSuchMethodException e) {
      return false;
    }
  }

  /// Finds the route for a method and path. `HEAD` falls back to `GET`.
  ///
  /// A literal route costs one map lookup and no allocation: its match is built at boot.
  public RouteMatch match(Method method, String path) {
    String normalized = PathPattern.normalize(path);
    RouteFound found = find(method, normalized);
    if (found == null && method == Method.HEAD) {
      found = find(Method.GET, normalized);
    }
    if (found != null) {
      return found;
    }
    Set<Method> allowed = EnumSet.noneOf(Method.class);
    for (Method m : Method.values()) {
      if (find(m, normalized) != null) {
        allowed.add(m);
      }
    }
    if (allowed.contains(Method.GET)) {
      allowed.add(Method.HEAD);
    }
    return allowed.isEmpty() ? RouteNotFound.INSTANCE : new MethodNotAllowed(allowed);
  }

  private @Nullable RouteFound find(Method method, String normalized) {
    Map<String, RouteFound> lit = literal.get(method);
    if (lit != null) {
      RouteFound prebuilt = lit.get(normalized);
      if (prebuilt != null) {
        return prebuilt;
      }
    }
    List<CompiledRoute> dyn = dynamic.get(method);
    if (dyn == null) {
      return null;
    }
    for (int i = 0, n = dyn.size(); i < n; i++) {
      CompiledRoute c = dyn.get(i);
      @Nullable String[] values = c.pattern().match(normalized);
      if (values != null) {
        @SuppressWarnings("NullAway") // every slot is filled when match returns non-null
        String[] filled = values;
        return new RouteFound(
            c.route(), c.pipeline(), PathParams.of(c.pattern().paramNameArray(), filled));
      }
    }
    return null;
  }

  /// The fallback for a path that matched no route, with its middleware, or null.
  public @Nullable Handler fallback(String path) {
    if (fallbacks.isEmpty()) {
      return null;
    }
    String normalized = PathPattern.normalize(path);
    for (int i = 0, n = fallbacks.size(); i < n; i++) {
      FallbackRoute f = fallbacks.get(i);
      if (f.covers(normalized)) {
        return f.pipeline();
      }
    }
    return null;
  }

  /// Every route, in declaration order.
  public List<Route> routes() {
    return routes;
  }

  public UrlGenerator urls() {
    return urls;
  }
}
