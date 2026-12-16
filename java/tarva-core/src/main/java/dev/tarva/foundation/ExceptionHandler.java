package dev.tarva.foundation;

import dev.tarva.http.Request;
import dev.tarva.http.Response;
import org.slf4j.LoggerFactory;

/// Turns an exception from a handler or middleware into a response.
@FunctionalInterface
public interface ExceptionHandler {

  /// `debug` is `APP_DEBUG`: when true, the response may show the exception's details.
  Response render(Request request, Throwable error, boolean debug);

  /// Reports an exception without rendering a response (for example when a terminable
  /// middleware's `terminate` hook throws after the response has already been produced).
  default void report(Request request, Throwable error) {
    LoggerFactory.getLogger(ExceptionHandler.class)
        .atError()
        .setMessage("unhandled exception")
        .addKeyValue("method", request.method())
        .addKeyValue("path", request.path())
        .addKeyValue("request_id", Current.requestId())
        .setCause(error)
        .log();
  }
}
