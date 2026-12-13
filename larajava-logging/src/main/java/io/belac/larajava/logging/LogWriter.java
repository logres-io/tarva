package io.belac.larajava.logging;

import io.belac.larajava.context.Context;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.KeyValuePair;
import org.slf4j.event.Level;

/// Writes one event as one line, synchronously: an asynchronous appender would need a platform
/// thread of its own. A lock, not `synchronized`, keeps lines whole without pinning a virtual
/// thread to its carrier.
///
/// Text: `2026-12-12T19:23:45.123Z WARN  app.Jobs - retrying job=42 queue=high`, then the stack
/// trace if there is one. JSON: one object per line with `time`, `level`, `logger`, `message`,
/// each key-value pair, and `error` and `trace` for an exception.
final class LogWriter {

  private final @Nullable LogSink sink;
  private final boolean json;
  private final InstantSource clock;
  private final ReentrantLock lock = new ReentrantLock();

  LogWriter(@Nullable LogSink sink, boolean json, InstantSource clock) {
    this.sink = sink;
    this.json = json;
    this.clock = clock;
  }

  void write(
      Level level,
      String logger,
      @Nullable String message,
      @Nullable List<KeyValuePair> pairs,
      @Nullable Throwable error) {
    if (sink == null) {
      return;
    }
    Instant now = clock.instant();
    Map<String, Object> ctx = Context.all();
    StringBuilder line = new StringBuilder(160);
    String time = now.truncatedTo(ChronoUnit.MILLIS).toString();
    if (json) {
      json(line, time, level, logger, message, ctx, pairs, error);
    } else {
      text(line, time, level, logger, message, ctx, pairs, error);
    }
    byte[] bytes = line.toString().getBytes(StandardCharsets.UTF_8);
    lock.lock();
    try {
      sink.write(bytes, now);
    } catch (IOException e) {
      // Nowhere left to report it.
    } finally {
      lock.unlock();
    }
  }

  private static void text(
      StringBuilder line,
      String time,
      Level level,
      String logger,
      @Nullable String message,
      Map<String, Object> ctx,
      @Nullable List<KeyValuePair> pairs,
      @Nullable Throwable error) {
    line.append(time).append(' ').append(level.name());
    for (int pad = level.name().length(); pad < 5; pad++) {
      line.append(' ');
    }
    line.append(' ').append(logger).append(" - ").append(message == null ? "" : message);
    if (!ctx.isEmpty()) {
      for (Map.Entry<String, Object> e : ctx.entrySet()) {
        appendTextPair(line, e.getKey(), e.getValue());
      }
    }
    if (pairs != null) {
      for (KeyValuePair pair : pairs) {
        appendTextPair(line, pair.key, pair.value);
      }
    }
    line.append('\n');
    if (error != null) {
      line.append(trace(error));
    }
  }

  private static void appendTextPair(StringBuilder line, String key, @Nullable Object rawValue) {
    line.append(' ').append(key).append('=');
    String value = String.valueOf(rawValue);
    if (plain(value)) {
      line.append(value);
    } else {
      quote(line, value);
    }
  }

  private static void json(
      StringBuilder line,
      String time,
      Level level,
      String logger,
      @Nullable String message,
      Map<String, Object> ctx,
      @Nullable List<KeyValuePair> pairs,
      @Nullable Throwable error) {
    line.append("{\"time\":\"").append(time).append("\",\"level\":\"").append(level.name()).append("\",\"logger\":");
    quote(line, logger);
    line.append(",\"message\":");
    quote(line, message == null ? "" : message);
    if (!ctx.isEmpty()) {
      for (Map.Entry<String, Object> e : ctx.entrySet()) {
        appendJsonPair(line, e.getKey(), e.getValue());
      }
    }
    if (pairs != null) {
      for (KeyValuePair pair : pairs) {
        appendJsonPair(line, pair.key, pair.value);
      }
    }
    if (error != null) {
      line.append(",\"error\":");
      quote(line, error.toString());
      line.append(",\"trace\":");
      quote(line, trace(error));
    }
    line.append("}\n");
  }

  private static void appendJsonPair(StringBuilder line, String key, @Nullable Object value) {
    line.append(',');
    quote(line, key);
    line.append(':');
    if (value instanceof Number || value instanceof Boolean) {
      line.append(value);
    } else if (value == null) {
      line.append("null");
    } else {
      quote(line, value.toString());
    }
  }

  private static String trace(Throwable error) {
    StringWriter trace = new StringWriter(1024);
    error.printStackTrace(new PrintWriter(trace));
    return trace.toString();
  }

  private static boolean plain(String value) {
    if (value.isEmpty()) {
      return false;
    }
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c <= ' ' || c == '"' || c == '=' || c == '\\') {
        return false;
      }
    }
    return true;
  }

  /// Appends the value as a JSON string.
  private static void quote(StringBuilder line, String value) {
    line.append('"');
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> line.append("\\\"");
        case '\\' -> line.append("\\\\");
        case '\n' -> line.append("\\n");
        case '\r' -> line.append("\\r");
        case '\t' -> line.append("\\t");
        default -> {
          if (c < 0x20) {
            line.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 0xF, 16));
          } else {
            line.append(c);
          }
        }
      }
    }
    line.append('"');
  }
}
