package io.belac.larajava.foundation;

import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// Turns an exception from a handler or middleware into a response.
@FunctionalInterface
public interface ExceptionHandler {

  /// `debug` is `APP_DEBUG`: when true, the response may show the exception's details.
  Response render(Request request, Throwable error, boolean debug);
}
