package dev.seroni.console;

import java.util.List;

/// Result of running a console command via [TestConsole#artisan(String...)], with Laravel-style
/// fluent assertions on exit code, stdout, and stderr.
public final class PendingCommand {

  private final int exitCode;
  private final String output;
  private final String errorOutput;

  PendingCommand(int exitCode, String output, String errorOutput) {
    this.exitCode = exitCode;
    this.output = output;
    this.errorOutput = errorOutput;
  }

  /// Returns the command's exit code.
  public int exitCode() {
    return exitCode;
  }

  /// Returns the captured standard output.
  public String output() {
    return output;
  }

  /// Returns the captured error output.
  public String errorOutput() {
    return errorOutput;
  }

  /// Returns the captured standard output split into lines.
  public List<String> outputLines() {
    return output.lines().toList();
  }

  /// Asserts that the command exited with `expected`.
  public PendingCommand assertExitCode(int expected) {
    if (exitCode != expected) {
      throw new AssertionError(
          "Expected exit code " + expected + ", got " + exitCode
              + "\nstdout:\n" + output
              + (errorOutput.isEmpty() ? "" : "\nstderr:\n" + errorOutput));
    }
    return this;
  }

  /// Asserts that the command exited with code `0`.
  public PendingCommand assertSuccessful() {
    return assertExitCode(0);
  }

  /// Alias for [#assertSuccessful()].
  public PendingCommand assertOk() {
    return assertSuccessful();
  }

  /// Asserts that the command exited with a non-zero exit code.
  public PendingCommand assertFailed() {
    if (exitCode == 0) {
      throw new AssertionError(
          "Expected command to fail (non-zero exit code), but got 0\nstdout:\n" + output);
    }
    return this;
  }

  /// Asserts that standard output contains a line matching `expectedLine` (or, if `expectedLine`
  /// contains line breaks, that normalized output contains the block).
  public PendingCommand expectsOutput(String expectedLine) {
    if (expectedLine.contains("\n")) {
      String normOut = normalize(output);
      String normExp = normalize(expectedLine);
      if (!normOut.contains(normExp)) {
        throw new AssertionError(
            "Expected output to contain:\n" + expectedLine + "\nActual output:\n" + output);
      }
      return this;
    }
    boolean found = output.lines().anyMatch(line -> line.equals(expectedLine));
    if (!found) {
      throw new AssertionError(
          "Expected output line [" + expectedLine + "] not found.\nActual output:\n" + output);
    }
    return this;
  }

  /// Asserts that standard output contains `substring`.
  public PendingCommand expectsOutputToContain(String substring) {
    if (!output.contains(substring)) {
      throw new AssertionError(
          "Expected output to contain [" + substring + "].\nActual output:\n" + output);
    }
    return this;
  }

  /// Asserts that no line in standard output equals `unexpectedLine`.
  public PendingCommand doesntExpectOutput(String unexpectedLine) {
    boolean found = output.lines().anyMatch(line -> line.equals(unexpectedLine));
    if (found) {
      throw new AssertionError(
          "Unexpected output line [" + unexpectedLine + "] was printed.\nActual output:\n"
              + output);
    }
    return this;
  }

  /// Asserts that standard output does not contain `substring`.
  public PendingCommand doesntExpectOutputToContain(String substring) {
    if (output.contains(substring)) {
      throw new AssertionError(
          "Expected output not to contain [" + substring + "].\nActual output:\n" + output);
    }
    return this;
  }

  /// Asserts that error output contains a line matching `expectedLine`.
  public PendingCommand expectsErrorOutput(String expectedLine) {
    boolean found = errorOutput.lines().anyMatch(line -> line.equals(expectedLine));
    if (!found) {
      throw new AssertionError(
          "Expected error output line [" + expectedLine + "] not found.\nActual stderr:\n"
              + errorOutput);
    }
    return this;
  }

  /// Asserts that error output contains `substring`.
  public PendingCommand expectsErrorOutputToContain(String substring) {
    if (!errorOutput.contains(substring)) {
      throw new AssertionError(
          "Expected error output to contain [" + substring + "].\nActual stderr:\n"
              + errorOutput);
    }
    return this;
  }

  private static String normalize(String text) {
    return text.replace("\r\n", "\n");
  }
}
