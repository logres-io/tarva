package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Registered job definition mapping a stable job name and payload class to its handler and retry
/// policy.
@ValueBased
public record JobRegistration<P>(
    String name,
    Class<P> payloadType,
    @Nullable String queue,
    @Nullable String connection,
    int maxAttempts,
    int maxExceptions,
    Backoff backoff,
    @Nullable Duration retryUntil,
    @Nullable Boolean afterCommit,
    JobHandler<P> handler,
    @Nullable JobFailureHandler<P> failureHandler) {

  public JobRegistration {
    if (name.isBlank()) {
      throw new IllegalArgumentException("job name must not be blank");
    }
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1");
    }
    if (maxExceptions < 0) {
      throw new IllegalArgumentException("maxExceptions must not be negative");
    }
  }

  void invoke(Object payload) throws Exception {
    handler.handle(payloadType.cast(payload));
  }

  void invokeFailed(Object payload, Throwable error) throws Exception {
    if (failureHandler != null) {
      failureHandler.failed(payloadType.cast(payload), error);
    }
  }
}
