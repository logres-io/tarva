package io.belac.larajava.logging;

import io.belac.larajava.config.Env;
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

  private LogSettings(int threshold, String channel, boolean json, String[] prefixes, int[] thresholds) {
    this.threshold = threshold;
    this.channel = channel;
    this.json = json;
    this.prefixes = prefixes;
    this.thresholds = thresholds;
  }

  /// The defaults: `info` and above, as text, to standard error.
  public static LogSettings defaults() {
    return new LogSettings(
        Level.INFO.toInt(),
        "stderr",
        false,
        new String[] {"io.netty", "io.vertx"},
        new int[] {Level.WARN.toInt(), Level.WARN.toInt()});
  }

  /// Reads the `LOG_*` variables. A value that is not understood falls back to its default: a
  /// logger that fails on a spelling mistake takes the application down with it.
  public static LogSettings from(Env env) {
    int threshold = threshold(env.get("LOG_LEVEL"), Level.INFO.toInt());
    String channel = lower(env.get("LOG_CHANNEL"), "stderr");
    if (!channel.equals("stdout") && !channel.equals("null")) {
      channel = "stderr";
    }
    boolean json = lower(env.get("LOG_FORMAT"), "text").equals("json");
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
    return new LogSettings(threshold, channel, json, prefixes.toArray(new String[0]), levels);
  }

  /// The same settings with another lowest level.
  public LogSettings withLevel(Level level) {
    return new LogSettings(level.toInt(), channel, json, prefixes, thresholds);
  }

  /// The same settings written as JSON, or as text.
  public LogSettings withJson(boolean asJson) {
    return new LogSettings(threshold, channel, asJson, prefixes, thresholds);
  }

  /// `stderr`, `stdout` or `null`.
  public String channel() {
    return channel;
  }

  public boolean json() {
    return json;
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
