package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Method;
import java.util.Set;
import java.util.stream.Collectors;

/// The path exists, but not for this method.
@ValueBased
public record MethodNotAllowed(Set<Method> allowed) implements RouteMatch {

  public MethodNotAllowed {
    allowed = Set.copyOf(allowed);
  }

  /// The `Allow` header value, in a stable order.
  public String allowHeader() {
    return allowed.stream().sorted().map(Enum::name).collect(Collectors.joining(", "));
  }
}
