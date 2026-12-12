package io.belac.larajava.process;

/// Thrown when a process exceeds its total or idle timeout and is terminated.
public final class ProcessTimeoutException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final transient ProcessResult result;
  private final boolean idle;

  public ProcessTimeoutException(ProcessResult result, boolean idle) {
    super("process '" + result.command() + "' "
        + (idle ? "exceeded idle timeout" : "timed out"));
    this.result = result;
    this.idle = idle;
  }

  public ProcessResult result() {
    return result;
  }

  public boolean isIdle() {
    return idle;
  }
}
