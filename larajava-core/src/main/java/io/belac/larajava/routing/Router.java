package io.belac.larajava.routing;

import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.inertia.Inertia;
import io.belac.larajava.view.Views;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/// Where routes are declared, as in a Laravel app's `routes/web` and `routes/api` files.
///
/// A `GET` route also answers `HEAD`. Literal paths win over paths with parameters, so
/// `/posts/create` is found before `/posts/{post}` whatever the order of declaration; among
/// routes with parameters, the first declared wins.
public final class Router {

  private final List<RouteBuilder> routes = new ArrayList<>();
  private final List<RouteBuilder> fallbacks = new ArrayList<>();
  private final Deque<GroupScope> scopes = new ArrayDeque<>();

  public Router() {
    scopes.push(GroupScope.ROOT);
  }

  public RouteBuilder get(String uri, Handler handler) {
    return match(EnumSet.of(Method.GET), uri, handler);
  }

  public RouteBuilder post(String uri, Handler handler) {
    return match(EnumSet.of(Method.POST), uri, handler);
  }

  public RouteBuilder put(String uri, Handler handler) {
    return match(EnumSet.of(Method.PUT), uri, handler);
  }

  public RouteBuilder patch(String uri, Handler handler) {
    return match(EnumSet.of(Method.PATCH), uri, handler);
  }

  public RouteBuilder delete(String uri, Handler handler) {
    return match(EnumSet.of(Method.DELETE), uri, handler);
  }

  public RouteBuilder options(String uri, Handler handler) {
    return match(EnumSet.of(Method.OPTIONS), uri, handler);
  }

  /// Static view route (matching Laravel's `route.View("/about", "about")`).
  public RouteBuilder view(String uri, String viewName) {
    return get(uri, request -> Views.of(viewName));
  }

  /// Static view route with fixed data.
  public RouteBuilder view(String uri, String viewName, Map<String, ?> data) {
    Map<String, ?> copy = Map.copyOf(data);
    return get(uri, request -> Views.of(viewName, copy));
  }

  /// A page with no handler of its own (Laravel's `Route::inertia('/about', 'About')`).
  public RouteBuilder inertia(String uri, String component) {
    return get(uri, request -> Inertia.render(component));
  }

  /// An Inertia page with fixed props.
  public RouteBuilder inertia(String uri, String component, Map<String, ?> props) {
    Map<String, ?> copy = Map.copyOf(props);
    return get(uri, request -> Inertia.render(component, copy));
  }

  /// Handles the `GET` and `HEAD` requests that match no route, under the current group's
  /// prefix, with the group's middleware; the longest prefix wins. Without one such a request
  /// gets a plain `404`.
  ///
  /// A file in the public directory is served before the fallback runs. Other methods never
  /// reach it, so a form posted to a missing page gets a `404`, not a `419` from CSRF
  /// protection. A fallback at the root does not answer for `/api`, whose unknown paths get a
  /// JSON `404`; declare one under `/api` to handle those.
  public RouteBuilder fallback(Handler handler) {
    RouteBuilder b = new RouteBuilder(EnumSet.of(Method.GET), "/", handler, current());
    fallbacks.add(b);
    return b;
  }

  /// Every method.
  public RouteBuilder any(String uri, Handler handler) {
    return match(EnumSet.allOf(Method.class), uri, handler);
  }

  public RouteBuilder match(Set<Method> methods, String uri, Handler handler) {
    if (methods.isEmpty()) {
      throw new IllegalArgumentException("a route needs at least one method: " + uri);
    }
    RouteBuilder b = new RouteBuilder(methods, uri, handler, current());
    routes.add(b);
    return b;
  }

  /// Starts a group under a path prefix.
  public RouteGroup prefix(String pathPrefix) {
    return new RouteGroup(this).prefix(pathPrefix);
  }

  /// Starts a group with a route-name prefix.
  public RouteGroup name(String routeNamePrefix) {
    return new RouteGroup(this).name(routeNamePrefix);
  }

  /// Starts a group with middleware by alias or group name.
  public RouteGroup middleware(String... names) {
    return new RouteGroup(this).middleware(names);
  }

  /// Starts a group with middleware instances.
  public RouteGroup middleware(Middleware... instances) {
    return new RouteGroup(this).middleware(instances);
  }

  /// Registers a RESTful resource (`index`, `create`, `store`, `show`, `edit`, `update`,
  /// `destroy`), supporting dot-nested names such as `"photos.comments"`.
  public Router resource(String name, Consumer<ResourceBuilder> configure) {
    ResourceBuilder rb = new ResourceBuilder(name, false, false);
    configure.accept(rb);
    rb.register(this);
    return this;
  }

  /// Registers an API RESTful resource (omitting `create` and `edit`).
  public Router apiResource(String name, Consumer<ResourceBuilder> configure) {
    ResourceBuilder rb = new ResourceBuilder(name, false, true);
    configure.accept(rb);
    rb.register(this);
    return this;
  }

  /// Registers a singleton resource (`show`, `edit`, `update`, plus optional `creatable()` /
  /// `destroyable()`).
  public Router singleton(String name, Consumer<ResourceBuilder> configure) {
    ResourceBuilder rb = new ResourceBuilder(name, true, false);
    configure.accept(rb);
    rb.register(this);
    return this;
  }

  /// Registers an API singleton resource (`show`, `update`).
  public Router apiSingleton(String name, Consumer<ResourceBuilder> configure) {
    ResourceBuilder rb = new ResourceBuilder(name, true, true);
    configure.accept(rb);
    rb.register(this);
    return this;
  }

  void within(GroupScope scope, Consumer<Router> body) {
    scopes.push(current().nest(scope));
    try {
      body.accept(this);
    } finally {
      scopes.pop();
    }
  }

  private GroupScope current() {
    GroupScope s = scopes.peek();
    return s == null ? GroupScope.ROOT : s;
  }

  /// Resolves middleware and builds the route table. Fails on duplicate routes or names and on
  /// unknown middleware.
  public RouteTable compile(MiddlewareRegistry registry) {
    return RouteTable.build(routes, fallbacks, registry, UnaryOperator.identity());
  }

  /// [#compile(MiddlewareRegistry)], with `boundary` around each route's handler and middleware.
  public RouteTable compile(MiddlewareRegistry registry, UnaryOperator<Handler> boundary) {
    return RouteTable.build(routes, fallbacks, registry, boundary);
  }
}
