package io.belac.larajava.process;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A recorded command captured by [ProcessFake] for assertions and dynamic callbacks.
@ValueBased
public record RecordedCommand(
    String commandLine,
    @Nullable String program,
    List<String> args,
    @Nullable String script,
    @Nullable Path dir,
    Duration timeout,
    @Nullable Duration idleTimeout,
    Map<String, String> env,
    byte[] inputBytes) {

  public RecordedCommand {
    args = List.copyOf(args);
    env = Map.copyOf(env);
  }

  public String input() {
    return new String(inputBytes, StandardCharsets.UTF_8);
  }

  @Override
  public String toString() {
    return commandLine;
  }
}
