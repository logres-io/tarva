package io.belac.larajava.process;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;

/// The outcome of a completed process: command line, exit code, stdout, and stderr.
@ValueBased
public record ProcessResult(
    String command,
    int exitCode,
    byte[] outputBytes,
    byte[] errorOutputBytes) {

  public String output() {
    return new String(outputBytes, StandardCharsets.UTF_8);
  }

  public String errorOutput() {
    return new String(errorOutputBytes, StandardCharsets.UTF_8);
  }

  public boolean successful() {
    return exitCode == 0;
  }

  public boolean failed() {
    return exitCode != 0;
  }

  public boolean seeInOutput(String needle) {
    return output().contains(needle);
  }

  public boolean seeInErrorOutput(String needle) {
    return errorOutput().contains(needle);
  }

  /// Returns this result when exit code is 0, or throws [ProcessFailedException].
  public ProcessResult ensureSuccessful() {
    if (!successful()) {
      throw new ProcessFailedException(this);
    }
    return this;
  }
}
