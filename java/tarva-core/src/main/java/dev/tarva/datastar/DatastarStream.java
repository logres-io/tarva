package dev.tarva.datastar;

/// Produces the events of one Datastar SSE stream.
@FunctionalInterface
public interface DatastarStream {

  void run(ServerSentEventGenerator sse) throws Exception;
}
