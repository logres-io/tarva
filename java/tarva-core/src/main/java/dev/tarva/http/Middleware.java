package dev.tarva.http;

/// Wraps the rest of the pipeline: do something before, call `next`, do something after, or
/// answer without calling `next` at all.
@FunctionalInterface
public interface Middleware {

  Response handle(Request request, Handler next) throws Exception;

  /// Runs after the response has been produced (and sent to the client when served over HTTP).
  /// Override for post-response work such as flushing metrics, writing audit logs, or releasing
  /// resources. Exceptions thrown here are reported without failing the already-produced response.
  default void terminate(Request request, Response response) throws Exception {}
}
