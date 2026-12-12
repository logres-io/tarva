package io.belac.larajava.foundation;

import io.belac.larajava.http.Request;

/// The request being served and its id. Bound once per request; after routing, the request is
/// re-pointed at the copy that carries route parameters, which saves a second scoped binding.
final class RequestScope {

  private final String requestId;
  // Written by the request's own thread; volatile because task threads started earlier may read.
  private volatile Request request;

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
}
