package io.belac.larajava.routing;

import io.belac.larajava.http.Middleware;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/// Settings shared by a group of routes, ended by [#group(Consumer)]:
///
/// ```java
/// router.prefix("/api").name("api.").middleware("api").group(api -> {
///   api.get("/time", Time::now).name("time");   // GET /api/time, named api.time
/// });
/// ```
public final class RouteGroup {

  private final Router router;
  private String prefix = "";
  private String namePrefix = "";
  private final List<MiddlewareEntry> middleware = new ArrayList<>();

  RouteGroup(Router router) {
    this.router = router;
  }

  public RouteGroup prefix(String pathPrefix) {
    this.prefix = PathPattern.join(prefix, pathPrefix);
    return this;
  }

  public RouteGroup name(String routeNamePrefix) {
    this.namePrefix = namePrefix + routeNamePrefix;
    return this;
  }

  public RouteGroup middleware(String... names) {
    for (String n : names) {
      middleware.add(MiddlewareEntry.named(n));
    }
    return this;
  }

  public RouteGroup middleware(Middleware... instances) {
    for (Middleware m : instances) {
      middleware.add(MiddlewareEntry.of(m));
    }
    return this;
  }

  /// Declares the routes inside the group.
  public void group(Consumer<Router> routes) {
    router.within(new GroupScope(prefix, namePrefix, middleware), routes);
  }
}
