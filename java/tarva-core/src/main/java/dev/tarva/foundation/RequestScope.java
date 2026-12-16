package dev.tarva.foundation;

import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// The request being served and its id. Bound once per request; after routing, the request is
/// re-pointed at the copy that carries route parameters, which saves a second scoped binding.
final class RequestScope {

  private final String requestId;
  // Written by the request's own thread; volatile because task threads started earlier may read.
  private volatile Request request;
  private @Nullable Map<String, @Nullable Object> attributes;
  private @Nullable List<Middleware> terminables;

  RequestScope(Request request, String requestId) {
    this.request = request;
    this.requestId = requestId;
  }

  Request request() {
    return request;
  }

  String requestId() {
    return requestId;
  }

  void routed(Request routedRequest) {
    this.request = routedRequest;
  }

  @Nullable Object attribute(String key) {
    Map<String, @Nullable Object> map = attributes;
    return map == null ? null : map.get(key);
  }

  void setAttribute(String key, @Nullable Object value) {
    Map<String, @Nullable Object> map = attributes;
    if (map == null) {
      map = new HashMap<>(4);
      attributes = map;
    }
    map.put(key, value);
  }

  void addTerminable(Middleware middleware) {
    List<Middleware> list = terminables;
    if (list == null) {
      list = new ArrayList<>(4);
      terminables = list;
    }
    list.add(middleware);
  }

  @Nullable List<Middleware> terminables() {
    return terminables;
  }
}
