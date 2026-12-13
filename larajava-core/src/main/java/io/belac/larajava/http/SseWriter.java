package io.belac.larajava.http;

/// Produces Server-Sent Events on a [SseStream] (used by `Response.streamEvents(...)`).
@FunctionalInterface
public interface SseWriter {

  void write(SseStream stream) throws Exception;
}
