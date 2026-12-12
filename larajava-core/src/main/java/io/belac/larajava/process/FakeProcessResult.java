package io.belac.larajava.process;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;

/// A canned process outcome returned by [ProcessFake].
@ValueBased
public record FakeProcessResult(int exitCode, String output, String errorOutput)
    implements ProcessAnswer {

  public static FakeProcessResult ok() {
    return new FakeProcessResult(0, "", "");
  }

  public static FakeProcessResult output(String output) {
    return new FakeProcessResult(0, output, "");
  }

  public static FakeProcessResult failed(int exitCode, String errorOutput) {
    return new FakeProcessResult(exitCode, "", errorOutput);
  }

  public FakeProcessResult withExitCode(int code) {
    return new FakeProcessResult(code, output, errorOutput);
  }

  public FakeProcessResult withOutput(String out) {
    return new FakeProcessResult(exitCode, out, errorOutput);
  }

  public FakeProcessResult withErrorOutput(String err) {
    return new FakeProcessResult(exitCode, output, err);
  }

  ProcessResult toProcessResult(String command) {
    return new ProcessResult(
        command,
        exitCode,
        output.getBytes(StandardCharsets.UTF_8),
        errorOutput.getBytes(StandardCharsets.UTF_8));
  }
}
