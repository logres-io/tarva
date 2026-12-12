package io.belac.larajava.queue;

/// Raised when a queued job exhausts its allowed attempts or retry window.
public final class MaxAttemptsExceededException extends QueueException {

  private static final long serialVersionUID = 1L;

  public MaxAttemptsExceededException(String jobName, int attempts) {
    super("job '" + jobName + "' has been attempted too many times (" + attempts + ")");
  }
}
