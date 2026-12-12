package io.belac.larajava.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// The environment an application reads its settings from: the process environment laid over a
/// `.env` file in the base directory, so a real environment variable always wins. Immutable.
///
/// Tests build one with [#of(Map)] and never touch the real environment.
public final class Env {

  private final Map<String, String> values;

  private Env(Map<String, String> values) {
    this.values = Map.copyOf(values);
  }

  /// An environment holding exactly these values.
  public static Env of(Map<String, String> values) {
    return new Env(values);
  }

  /// Reads `.env` from `baseDir` (if present) under the process environment.
  public static Env load(Path baseDir) {
    return load(baseDir, System.getenv());
  }

  /// Reads `.env` from `baseDir` (if present) under the given process environment.
  public static Env load(Path baseDir, Map<String, String> processEnv) {
    Path file = baseDir.resolve(".env");
    Map<String, String> merged = new HashMap<>();
    if (Files.isRegularFile(file)) {
      try {
        merged.putAll(DotEnv.parse(Files.readString(file, StandardCharsets.UTF_8), processEnv));
      } catch (IOException e) {
        throw new UncheckedIOException("cannot read " + file, e);
      }
    }
    merged.putAll(processEnv);
    return new Env(merged);
  }

  /// The value of one variable, or null when it is not set.
  public @Nullable String get(String name) {
    return values.get(name);
  }

  /// Every variable, read-only.
  public Map<String, String> asMap() {
    return values;
  }
}
