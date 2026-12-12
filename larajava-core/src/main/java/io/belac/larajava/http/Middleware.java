package io.belac.larajava.http;

/// Wraps the rest of the pipeline: do something before, call `next`, do something after, or
/// answer without calling `next` at all.
@FunctionalInterface
public interface Middleware {

  Response handle(Request request, Handler next) throws Exception;
}
