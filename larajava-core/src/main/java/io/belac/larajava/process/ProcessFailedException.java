package io.belac.larajava.process;

/// Thrown when a process exits with a non-zero exit code and `ensureSuccessful()` is enabled.
public final class ProcessFailedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final transient ProcessResult result;

  public ProcessFailedException(ProcessResult result) {
    super(buildMessage(result));
    this.result = result;
  }

  public ProcessResult result() {
    return result;
  }

  private static String buildMessage(ProcessResult result) {
    String tail = result.errorOutput().isEmpty() ? result.output() : result.errorOutput();
    if (tail.length() > 300) {
      tail = tail.substring(tail.length() - 300);
    }
    return "process '" + result.command() + "' exited with code " + result.exitCode()
        + (tail.isBlank() ? "" : ": " + tail.strip());
  }
}
