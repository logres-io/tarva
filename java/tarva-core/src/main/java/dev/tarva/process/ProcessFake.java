package dev.tarva.process;

import dev.tarva.foundation.Application;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Per-application process fake for tests (matching Laravel Go's `processtest`), recording every
/// invoked command and returning faked results without spawning OS processes.
public final class ProcessFake {

  private final List<FakeProcessRule> rules = new CopyOnWriteArrayList<>();
  private final List<RecordedCommand> recorded = new CopyOnWriteArrayList<>();
  private volatile boolean preventStrays;

  private ProcessFake() {}

  /// Installs a fresh [ProcessFake] on `app`. Throws if a fake is already installed on `app`.
  public static ProcessFake on(Application app) {
    ProcessFake fake = new ProcessFake();
    app.run(() -> ProcessService.KEY.get().installFake(fake));
    return fake;
  }

  /// Removes any installed [ProcessFake] from `app`.
  public static void reset(Application app) {
    app.run(() -> ProcessService.KEY.get().replaceFake(null));
  }

  public static FakeProcessResult result() {
    return FakeProcessResult.ok();
  }

  public static FakeProcessResult result(String output) {
    return FakeProcessResult.output(output);
  }

  public static FakeProcessResult result(int exitCode, String output, String errorOutput) {
    return new FakeProcessResult(exitCode, output, errorOutput);
  }

  public static FakeProcessTimeout timedOut(FakeProcessResult partial) {
    return new FakeProcessTimeout(partial, false);
  }

  public static FakeProcessTimeout idleTimedOut(FakeProcessResult partial) {
    return new FakeProcessTimeout(partial, true);
  }

  public static FakeProcessStartError failedToStart(String message) {
    return new FakeProcessStartError(message);
  }

  public static FakeProcessSequence sequence(ProcessAnswer... answers) {
    return new FakeProcessSequence(List.of(answers));
  }

  public static FakeProcessCallback callback(Function<RecordedCommand, ProcessAnswer> fn) {
    return new FakeProcessCallback(fn);
  }

  public ProcessFake respond(String pattern, ProcessAnswer answer) {
    rules.add(new FakeProcessRule(pattern, answer));
    return this;
  }

  public ProcessFake preventStrayProcesses() {
    this.preventStrays = true;
    return this;
  }

  ProcessResult handle(
      RecordedCommand command,
      boolean quietly,
      @Nullable Consumer<OutputChunk> listener) {
    for (FakeProcessRule rule : rules) {
      if (CommandFormat.glob(rule.pattern(), command.commandLine())) {
        return evaluate(command, rule.answer(), quietly, listener);
      }
    }
    if (preventStrays) {
      throw new StrayProcessException("unexpected process: " + command.commandLine());
    }
    recorded.add(command);
    return new ProcessResult(command.commandLine(), 0, new byte[0], new byte[0]);
  }

  private ProcessResult evaluate(
      RecordedCommand command,
      ProcessAnswer answer,
      boolean quietly,
      @Nullable Consumer<OutputChunk> listener) {
    return switch (answer) {
      case FakeProcessResult r -> {
        recorded.add(command);
        deliverLines(r.output(), OutputKind.STDOUT, listener);
        deliverLines(r.errorOutput(), OutputKind.STDERR, listener);
        yield quietly
            ? new ProcessResult(command.commandLine(), r.exitCode(), new byte[0], new byte[0])
            : r.toProcessResult(command.commandLine());
      }
      case FakeProcessTimeout t -> {
        recorded.add(command);
        deliverLines(t.partial().output(), OutputKind.STDOUT, listener);
        deliverLines(t.partial().errorOutput(), OutputKind.STDERR, listener);
        throw new ProcessTimeoutException(
            t.partial().withExitCode(-1).toProcessResult(command.commandLine()), t.idle());
      }
      case FakeProcessStartError e -> {
        recorded.add(command);
        throw new ProcessStartException(e.message());
      }
      case FakeProcessSequence seq ->
          evaluate(command, seq.next(command.commandLine()), quietly, listener);
      case FakeProcessCallback cb ->
          evaluate(command, cb.handler().apply(command), quietly, listener);
    };
  }

  private static void deliverLines(
      String text, OutputKind kind, @Nullable Consumer<OutputChunk> listener) {
    if (listener == null || text.isEmpty()) {
      return;
    }
    int start = 0;
    while (start < text.length()) {
      int nl = text.indexOf('\n', start);
      int end = nl < 0 ? text.length() : nl + 1;
      String piece = text.substring(start, end);
      listener.accept(new OutputChunk(kind, piece.getBytes(StandardCharsets.UTF_8)));
      start = end;
    }
  }

  // ---- Assertions ------------------------------------------------------------------------

  public ProcessFake assertRan(String commandLine) {
    for (RecordedCommand c : recorded) {
      if (commandLine.equals(c.commandLine())) {
        return this;
      }
    }
    throw new AssertionError("expected process '" + commandLine + "' to have run, ran: " + recorded);
  }

  public ProcessFake assertRanTimes(String commandLine, int expected) {
    int count = 0;
    for (RecordedCommand c : recorded) {
      if (commandLine.equals(c.commandLine())) {
        count++;
      }
    }
    if (count != expected) {
      throw new AssertionError(
          "expected process '" + commandLine + "' to run " + expected + " time(s), got " + count);
    }
    return this;
  }

  public ProcessFake assertNotRan(String commandLine) {
    for (RecordedCommand c : recorded) {
      if (commandLine.equals(c.commandLine())) {
        throw new AssertionError("expected process '" + commandLine + "' not to have run");
      }
    }
    return this;
  }

  public ProcessFake assertRanInOrder(String... commandLines) {
    int idx = 0;
    for (RecordedCommand c : recorded) {
      if (idx < commandLines.length && commandLines[idx].equals(c.commandLine())) {
        idx++;
      }
    }
    if (idx != commandLines.length) {
      throw new AssertionError(
          "expected processes in order " + List.of(commandLines) + ", but ran " + recorded);
    }
    return this;
  }

  public ProcessFake assertNothingRan() {
    if (!recorded.isEmpty()) {
      throw new AssertionError("expected no processes to run, but ran: " + recorded);
    }
    return this;
  }

  public ProcessFake assertRanWhere(Predicate<RecordedCommand> predicate) {
    for (RecordedCommand c : recorded) {
      if (predicate.test(c)) {
        return this;
      }
    }
    throw new AssertionError("expected a process matching predicate, but none of "
        + recorded.size() + " ran matched");
  }

  public List<RecordedCommand> ran() {
    return List.copyOf(recorded);
  }
}
