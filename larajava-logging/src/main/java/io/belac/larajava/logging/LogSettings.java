package io.belac.larajava.logging;

import io.belac.larajava.config.Env;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.Level;

/// What to log, where and how.
///
/// | Setting | Variable | Default |
/// |---|---|---|
/// | lowest level written | `LOG_LEVEL` | `info` |
/// | where lines go | `LOG_CHANNEL` (`stderr`, `stdout`, `null`) | `stderr` |
/// | line format | `LOG_FORMAT` (`text`, `json`) | `text` |
/// | levels for loggers by name prefix | `LOG_LEVELS`, e.g. `app.jobs=debug,com.zaxxer=warn` | `io.netty=warn,io.vertx=warn` |
///
/// Netty and Vert.x are held at `warn` whatever `LOG_LEVEL` says, because their `debug` output
/// is thousands of lines about their own start-up; name them in `LOG_LEVELS` to hear them.
///
/// Laravel's level names are understood: `notice` is `info`, `warning` is `warn`, and
/// `critical`, `alert` and `emergency` are `error`. `off` writes nothing.
public final class LogSettings {

  /// One above the highest SLF4J level, so that nothing reaches it.
  static final int OFF = Level.ERROR.toInt() + 10;

  private final int threshold;
  private final String channel;
  private final boolean json;
  private final String[] prefixes;
  private final int[] thresholds;
  private final Path path;
  private final int dailyDays;
  private final List<String> stack;

  private LogSettings(
      int threshold,
      String channel,
      boolean json,
      String[] prefixes,
      int[] thresholds,
      Path path,
      int dailyDays,
      List<String> stack) {
    this.threshold = threshold;
    this.channel = channel;
    this.json = json;
    this.prefixes = prefixes;
    this.thresholds = thresholds;
    this.path = path;
    this.dailyDays = dailyDays;
    this.stack = List.copyOf(stack);
  }

  /// The defaults: `info` and above, as text, to standard error.
  public static LogSettings defaults() {
    return new LogSettings(
        Level.INFO.toInt(),
        "stderr",
        false,
        new String[] {"io.netty", "io.vertx"},
        new int[] {Level.WARN.toInt(), Level.WARN.toInt()},
        Path.of("storage/logs/larajava.log"),
        14,
        List.of("stderr"));
  }

  /// Reads the `LOG_*` variables. A value that is not understood falls back to its default: a
  /// logger that fails on a spelling mistake takes the application down with it.
  public static LogSettings from(Env env) {
    int threshold = threshold(env.get("LOG_LEVEL"), Level.INFO.toInt());
    String channel = lower(env.get("LOG_CHANNEL"), "stderr");
    if (!channel.equals("stdout")
        && !channel.equals("null")
        && !channel.equals("file")
        && !channel.equals("single")
        && !channel.equals("daily")
        && !channel.equals("stack")) {
      channel = "stderr";
    }
    boolean json = lower(env.get("LOG_FORMAT"), "text").equals("json");
    String rawPath = env.get("LOG_PATH");
    Path logPath = rawPath != null && !rawPath.isBlank()
        ? Path.of(rawPath.strip())
        : Path.of("storage/logs/larajava.log");
    int days = 14;
    String rawDays = env.get("LOG_DAYS");
    if (rawDays != null && !rawDays.isBlank()) {
      try {
        days = Math.max(1, Integer.parseInt(rawDays.strip()));
      } catch (NumberFormatException ignored) {
      }
    }
    List<String> stackChannels = new ArrayList<>();
    String rawStack = env.get("LOG_STACK");
    if (rawStack != null && !rawStack.isBlank()) {
      for (String part : rawStack.split(",")) {
        String c = part.strip().toLowerCase(Locale.ROOT);
        if (!c.isEmpty() && !c.equals("stack")) {
          stackChannels.add(c);
        }
      }
    }
    if (stackChannels.isEmpty()) {
      stackChannels.add("stderr");
    }
    List<String> prefixes = new ArrayList<>(List.of("io.netty", "io.vertx"));
    List<Integer> thresholds = new ArrayList<>(List.of(Level.WARN.toInt(), Level.WARN.toInt()));
    String overrides = env.get("LOG_LEVELS");
    if (overrides != null) {
      for (String entry : overrides.split(",")) {
        int equals = entry.indexOf('=');
        if (equals <= 0) {
          continue;
        }
        prefixes.add(entry.substring(0, equals).strip());
        thresholds.add(threshold(entry.substring(equals + 1), threshold));
      }
    }
    int[] levels = new int[thresholds.size()];
    for (int i = 0; i < levels.length; i++) {
      levels[i] = thresholds.get(i);
    }
    return new LogSettings(
        threshold, channel, json, prefixes.toArray(new String[0]), levels, logPath, days, stackChannels);
  }

  /// The same settings with another lowest level.
  public LogSettings withLevel(Level level) {
    return new LogSettings(level.toInt(), channel, json, prefixes, thresholds, path, dailyDays, stack);
  }

  /// The same settings written as JSON, or as text.
  public LogSettings withJson(boolean asJson) {
    return new LogSettings(threshold, channel, asJson, prefixes, thresholds, path, dailyDays, stack);
  }

  /// `stderr`, `stdout`, `file`/`single`, `daily`, `stack`, or `null`.
  public String channel() {
    return channel;
  }

  public boolean json() {
    return json;
  }

  public Path path() {
    return path;
  }

  public int dailyDays() {
    return dailyDays;
  }

  public List<String> stack() {
    return stack;
  }

  /// The lowest level a logger of this name writes, as an SLF4J level number. The longest
  /// matching prefix in `LOG_LEVELS` wins, and of two the same the later.
  int thresholdFor(String logger) {
    int best = -1;
    int result = threshold;
    for (int i = 0; i < prefixes.length; i++) {
      String prefix = prefixes[i];
      if (prefix.length() >= best && matches(logger, prefix)) {
        best = prefix.length();
        result = thresholds[i];
      }
    }
    return result;
  }

  private static boolean matches(String logger, String prefix) {
    return logger.startsWith(prefix)
        && (logger.length() == prefix.length() || logger.charAt(prefix.length()) == '.');
  }

  private static int threshold(@Nullable String name, int fallback) {
    return switch (lower(name, "")) {
      case "trace" -> Level.TRACE.toInt();
      case "debug" -> Level.DEBUG.toInt();
      case "info", "notice" -> Level.INFO.toInt();
      case "warn", "warning" -> Level.WARN.toInt();
      case "error", "critical", "alert", "emergency" -> Level.ERROR.toInt();
      case "off", "none" -> OFF;
      default -> fallback;
    };
  }

  private static String lower(@Nullable String value, String fallback) {
    return value == null || value.isBlank() ? fallback : value.strip().toLowerCase(Locale.ROOT);
  }
}
