package io.belac.larajava.process;

/// Thrown in tests when `ProcessFake.preventStrayProcesses()` is enabled or a sequence is exhausted
/// and a process has no matching fake answer.
public final class StrayProcessException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public StrayProcessException(String message) {
    super(message);
  }
}
