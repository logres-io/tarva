package io.belac.larajava.queue;

/// Invoked after a job permanently fails (after exhausting attempts, exceptions, or `retryUntil`).
@FunctionalInterface
public interface JobFailureHandler<P> {

  void failed(P payload, Throwable error) throws Exception;
}
