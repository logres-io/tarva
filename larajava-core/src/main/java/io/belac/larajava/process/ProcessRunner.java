package io.belac.larajava.process;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Immutable fluent builder for invoking external OS processes (matching Laravel Go's `process`
/// and Rust's `Process`). Safe to share as a template across virtual threads.
public final class ProcessRunner {

  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

  private final @Nullable Path dir;
  private final Duration timeout;
  private final @Nullable Duration idleTimeout;
  private final Map<String, String> env;
  private final Set<String> unsetEnv;
  private final boolean inheritEnv;
  private final byte[] inputBytes;
  private final boolean quietly;
  private final boolean ensureSuccessful;
  private final @Nullable Consumer<OutputChunk> listener;

  private ProcessRunner(
      @Nullable Path dir,
      Duration timeout,
      @Nullable Duration idleTimeout,
      Map<String, String> env,
      Set<String> unsetEnv,
      boolean inheritEnv,
      byte[] inputBytes,
      boolean quietly,
      boolean ensureSuccessful,
      @Nullable Consumer<OutputChunk> listener) {
    this.dir = dir;
    this.timeout = timeout;
    this.idleTimeout = idleTimeout;
    this.env = Map.copyOf(env);
    this.unsetEnv = Set.copyOf(unsetEnv);
    this.inheritEnv = inheritEnv;
    this.inputBytes = inputBytes;
    this.quietly = quietly;
    this.ensureSuccessful = ensureSuccessful;
    this.listener = listener;
  }

  static ProcessRunner defaults() {
    return new ProcessRunner(
        null, DEFAULT_TIMEOUT, null, Map.of(), Set.of(), true, new byte[0], false, false, null);
  }

  public ProcessRunner dir(Path workingDirectory) {
    return new ProcessRunner(
        workingDirectory, timeout, idleTimeout, env, unsetEnv, inheritEnv, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner dir(String workingDirectory) {
    return dir(Path.of(workingDirectory));
  }

  /// Sets the total timeout; pass `Duration.ZERO` (or call [#forever()]) to disable.
  public ProcessRunner timeout(Duration duration) {
    return new ProcessRunner(
        dir, duration, idleTimeout, env, unsetEnv, inheritEnv, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner forever() {
    return timeout(Duration.ZERO);
  }

  /// Kills the process if it produces no stdout/stderr output for `duration`.
  public ProcessRunner idleTimeout(Duration duration) {
    return new ProcessRunner(
        dir, timeout, duration, env, unsetEnv, inheritEnv, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner env(String name, String value) {
    Map<String, String> nextEnv = new LinkedHashMap<>(env);
    nextEnv.put(name, value);
    Set<String> nextUnset = new LinkedHashSet<>(unsetEnv);
    nextUnset.remove(name);
    return new ProcessRunner(
        dir, timeout, idleTimeout, nextEnv, nextUnset, inheritEnv, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner envs(Map<String, String> variables) {
    ProcessRunner current = this;
    for (Map.Entry<String, String> e : variables.entrySet()) {
      current = current.env(e.getKey(), e.getValue());
    }
    return current;
  }

  public ProcessRunner unsetEnv(String name) {
    Map<String, String> nextEnv = new LinkedHashMap<>(env);
    nextEnv.remove(name);
    Set<String> nextUnset = new LinkedHashSet<>(unsetEnv);
    nextUnset.add(name);
    return new ProcessRunner(
        dir, timeout, idleTimeout, nextEnv, nextUnset, inheritEnv, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner withoutInheritingEnv() {
    return new ProcessRunner(
        dir, timeout, idleTimeout, env, unsetEnv, false, inputBytes, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner input(String stdin) {
    return input(stdin.getBytes(StandardCharsets.UTF_8));
  }

  public ProcessRunner input(byte[] stdin) {
    return new ProcessRunner(
        dir, timeout, idleTimeout, env, unsetEnv, inheritEnv, stdin, quietly,
        ensureSuccessful, listener);
  }

  public ProcessRunner quietly() {
    return new ProcessRunner(
        dir, timeout, idleTimeout, env, unsetEnv, inheritEnv, inputBytes, true,
        ensureSuccessful, listener);
  }

  public ProcessRunner onOutput(Consumer<OutputChunk> outputListener) {
    return new ProcessRunner(
        dir, timeout, idleTimeout, env, unsetEnv, inheritEnv, inputBytes, quietly,
        ensureSuccessful, outputListener);
  }

  public ProcessRunner ensureSuccessful() {
    return new ProcessRunner(
        dir, timeout, idleTimeout, env, unsetEnv, inheritEnv, inputBytes, quietly,
        true, listener);
  }

  // ---- Execution -------------------------------------------------------------------------

  public ProcessResult run(String... command) {
    return run(List.of(command));
  }

  public ProcessResult run(List<String> command) {
    return start(command).waitForResult();
  }

  public ProcessResult shell(String script) {
    return startShell(script).waitForResult();
  }

  public RunningProcess start(String... command) {
    return start(List.of(command));
  }

  public RunningProcess start(List<String> command) {
    if (command.isEmpty()) {
      throw new IllegalArgumentException("command must not be empty");
    }
    String formatted = CommandFormat.format(command);
    String program = command.getFirst();
    List<String> args = command.size() > 1 ? command.subList(1, command.size()) : List.of();
    RecordedCommand recorded = new RecordedCommand(
        formatted, program, args, null, dir, timeout, idleTimeout, env, inputBytes);
    return launch(command, recorded);
  }

  public RunningProcess startShell(String script) {
    List<String> argv = isWindows()
        ? List.of("cmd", "/C", script)
        : List.of("sh", "-c", script);
    RecordedCommand recorded = new RecordedCommand(
        script, null, List.of(), script, dir, timeout, idleTimeout, env, inputBytes);
    return launch(argv, recorded);
  }

  private RunningProcess launch(List<String> argv, RecordedCommand recorded) {
    ProcessFake fake = ProcessService.KEY.isBound() ? ProcessService.KEY.get().fake() : null;
    if (fake != null) {
      try {
        ProcessResult result = fake.handle(recorded, quietly, listener);
        return RunningProcess.faked(recorded.commandLine(), result, ensureSuccessful);
      } catch (ProcessStartException | StrayProcessException e) {
        throw e;
      } catch (RuntimeException e) {
        return RunningProcess.fakedError(recorded.commandLine(), e);
      }
    }

    ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(argv));
    if (dir != null) {
      pb.directory(dir.toFile());
    }
    Map<String, String> pbEnv = pb.environment();
    if (!inheritEnv) {
      pbEnv.clear();
    } else {
      for (String key : unsetEnv) {
        pbEnv.remove(key);
      }
    }
    pbEnv.putAll(env);

    try {
      Process proc = pb.start();
      return new RunningProcess(
          recorded.commandLine(), proc, inputBytes, ensureSuccessful, quietly, timeout,
          idleTimeout, listener);
    } catch (IOException e) {
      throw new ProcessStartException(
          "failed to start process '" + recorded.commandLine() + "': " + e.getMessage(), e);
    }
  }

  private static boolean isWindows() {
    String os = System.getProperty("os.name", "");
    return os.toLowerCase(Locale.ROOT).contains("win");
  }
}
