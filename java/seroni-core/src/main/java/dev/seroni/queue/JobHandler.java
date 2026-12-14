package dev.seroni.queue;

/// Executes a queued job payload.
@FunctionalInterface
public interface JobHandler<P> {

  void handle(P payload) throws Exception;
}
