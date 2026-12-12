package io.belac.larajava.http;

/// Turns a request into a response. Runs on a virtual thread, so blocking I/O is fine.
@FunctionalInterface
public interface Handler {

  Response handle(Request request) throws Exception;
}
