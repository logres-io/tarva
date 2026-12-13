package io.belac.larajava.routing;

import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// One route being declared. Returned by `router.get(…)` and friends for chaining:
///
/// ```java
/// router.get("/posts/{post}", Posts::show).name("posts.show").whereNumber("post");
/// ```
public final class RouteBuilder {

  private final Set<Method> methods;
  private final String uri;
  private final Handler handler;
  private final String namePrefix;
  private final List<MiddlewareEntry> middleware;
  private final Set<String> excludedMiddlewareNames = new LinkedHashSet<>();
  private final Set<Class<? extends Middleware>> excludedMiddlewareTypes = new LinkedHashSet<>();
  private final Map<String, Pattern> constraints = new LinkedHashMap<>();
  private @Nullable String name;
  private long maxBodyBytes = -1;
  private @Nullable Duration timeout;

  RouteBuilder(Set<Method> methods, String uri, Handler handler, GroupScope scope) {
    this.methods = Set.copyOf(methods);
    this.uri = PathPattern.join(scope.prefix(), uri);
    this.handler = handler;
    this.namePrefix = scope.namePrefix();
    this.middleware = new ArrayList<>(scope.middleware());
  }

  /// Names the route, after any group name prefix: inside `name("api.")`, `name("time")` is
  /// `api.time`.
  public RouteBuilder name(String routeName) {
    this.name = namePrefix + routeName;
    return this;
  }

  /// Adds middleware by alias or group name, after the group's.
  public RouteBuilder middleware(String... names) {
    for (String n : names) {
      middleware.add(MiddlewareEntry.named(n));
    }
    return this;
  }

  /// Adds middleware instances, after the group's.
  public RouteBuilder middleware(Middleware... instances) {
    for (Middleware m : instances) {
      middleware.add(MiddlewareEntry.of(m));
    }
    return this;
  }

  /// Excludes middleware aliases or groups (for example `withoutMiddleware("csrf")`).
  public RouteBuilder withoutMiddleware(String... names) {
    for (String n : names) {
      excludedMiddlewareNames.add(n);
    }
    return this;
  }

  /// Excludes middleware by class (for example `withoutMiddleware(PreventRequestForgery.class)`).
  @SafeVarargs
  public final RouteBuilder withoutMiddleware(Class<? extends Middleware>... types) {
    for (Class<? extends Middleware> t : types) {
      excludedMiddlewareTypes.add(t);
    }
    return this;
  }

  /// Constrains a parameter to a regular expression over its whole decoded value.
  public RouteBuilder where(String param, String regex) {
    constraints.put(param, Pattern.compile(regex));
    return this;
  }

  public RouteBuilder whereNumber(String param) {
    return where(param, "[0-9]+");
  }

  public RouteBuilder whereAlpha(String param) {
    return where(param, "[A-Za-z]+");
  }

  public RouteBuilder whereAlphaNumeric(String param) {
    return where(param, "[A-Za-z0-9]+");
  }

  public RouteBuilder whereUuid(String param) {
    return where(param, "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  }

  /// Caps the allowed request body size for this route (`413 Payload Too Large` when exceeded).
  public RouteBuilder maxBodyBytes(long bytes) {
    if (bytes < 0) {
      throw new IllegalArgumentException("maxBodyBytes must not be negative, not " + bytes);
    }
    this.maxBodyBytes = bytes;
    return this;
  }

  /// Caps the handler execution duration for this route (`504 Gateway Timeout` when exceeded).
  public RouteBuilder timeout(Duration duration) {
    if (duration.isZero() || duration.isNegative()) {
      throw new IllegalArgumentException("route timeout must be positive");
    }
    this.timeout = duration;
    return this;
  }

  /// Builds a typed [RouteRef] for this named route, capturing its URI parameter names in order.
  public RouteRef ref() {
    if (name == null || name.isBlank()) {
      throw new IllegalStateException("call .name(...) before .ref() on route " + uri);
    }
    PathPattern pattern = PathPattern.parse(uri, constraints);
    return new RouteRef(name, pattern.parameterNames());
  }

  long maxBodyBytes() {
    return maxBodyBytes;
  }

  @Nullable Duration timeout() {
    return timeout;
  }

  Set<Method> methods() {
    return methods;
  }

  String uri() {
    return uri;
  }

  Handler handler() {
    return handler;
  }

  @Nullable String routeName() {
    return name;
  }

  List<MiddlewareEntry> middlewareEntries() {
    return middleware;
  }

  Set<String> excludedMiddlewareNames() {
    return excludedMiddlewareNames;
  }

  Set<Class<? extends Middleware>> excludedMiddlewareTypes() {
    return excludedMiddlewareTypes;
  }

  Map<String, Pattern> constraints() {
    return constraints;
  }
}
