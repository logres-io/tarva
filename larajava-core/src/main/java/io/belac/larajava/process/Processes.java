package io.belac.larajava.process;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/// Static entry point for invoking external processes (matching Laravel Go's `process.*` and
/// Rust's `laravel::process::*`).
public final class Processes {

  private Processes() {}

  public static ProcessRunner dir(Path workingDirectory) {
    return ProcessRunner.defaults().dir(workingDirectory);
  }

  public static ProcessRunner dir(String workingDirectory) {
    return ProcessRunner.defaults().dir(workingDirectory);
  }

  public static ProcessRunner timeout(Duration duration) {
    return ProcessRunner.defaults().timeout(duration);
  }

  public static ProcessRunner forever() {
    return ProcessRunner.defaults().forever();
  }

  public static ProcessRunner idleTimeout(Duration duration) {
    return ProcessRunner.defaults().idleTimeout(duration);
  }

  public static ProcessRunner env(String name, String value) {
    return ProcessRunner.defaults().env(name, value);
  }

  public static ProcessRunner envs(Map<String, String> variables) {
    return ProcessRunner.defaults().envs(variables);
  }

  public static ProcessRunner unsetEnv(String name) {
    return ProcessRunner.defaults().unsetEnv(name);
  }

  public static ProcessRunner withoutInheritingEnv() {
    return ProcessRunner.defaults().withoutInheritingEnv();
  }

  public static ProcessRunner input(String stdin) {
    return ProcessRunner.defaults().input(stdin);
  }

  public static ProcessRunner input(byte[] stdin) {
    return ProcessRunner.defaults().input(stdin);
  }

  public static ProcessRunner quietly() {
    return ProcessRunner.defaults().quietly();
  }

  public static ProcessRunner onOutput(Consumer<OutputChunk> outputListener) {
    return ProcessRunner.defaults().onOutput(outputListener);
  }

  public static ProcessRunner ensureSuccessful() {
    return ProcessRunner.defaults().ensureSuccessful();
  }

  public static ProcessResult run(String... command) {
    return ProcessRunner.defaults().run(command);
  }

  public static ProcessResult run(List<String> command) {
    return ProcessRunner.defaults().run(command);
  }

  public static ProcessResult shell(String script) {
    return ProcessRunner.defaults().shell(script);
  }

  public static RunningProcess start(String... command) {
    return ProcessRunner.defaults().start(command);
  }

  public static RunningProcess startShell(String script) {
    return ProcessRunner.defaults().startShell(script);
  }
}
