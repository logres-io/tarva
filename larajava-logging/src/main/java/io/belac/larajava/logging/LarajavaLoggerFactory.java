package io.belac.larajava.logging;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

/// Hands out loggers and holds what they write to. Settings can be replaced while running;
/// every logger already handed out follows.
final class LarajavaLoggerFactory implements ILoggerFactory {

  private final ConcurrentHashMap<String, LarajavaLogger> loggers = new ConcurrentHashMap<>();
  private volatile LogSettings settings;
  private volatile LogWriter writer;

  LarajavaLoggerFactory(LogSettings settings) {
    this.settings = settings;
    this.writer = new LogWriter(sinkFor(settings), settings.json(), InstantSource.system());
  }

  @Override
  public Logger getLogger(String name) {
    RuntimeSettings.load();
    LarajavaLogger logger = loggers.get(name);
    if (logger != null) {
      return logger;
    }
    return loggers.computeIfAbsent(name, n -> new LarajavaLogger(n, this, settings.thresholdFor(n)));
  }

  LogWriter writer() {
    return writer;
  }

  LogSettings settings() {
    return settings;
  }

  /// Replaces the settings, and the stream and clock when given.
  void configure(LogSettings newSettings, @Nullable OutputStream out, InstantSource clock) {
    this.settings = newSettings;
    LogSink sink = out != null ? new StreamLogSink(out) : sinkFor(newSettings);
    this.writer = new LogWriter(sink, newSettings.json(), clock);
    loggers.forEach((name, logger) -> logger.threshold(newSettings.thresholdFor(name)));
  }

  private static @Nullable LogSink sinkFor(LogSettings settings) {
    return sinkForChannel(settings.channel(), settings);
  }

  private static @Nullable LogSink sinkForChannel(String channel, LogSettings settings) {
    return switch (channel) {
      case "stdout" -> new StreamLogSink(new FileOutputStream(FileDescriptor.out));
      case "null" -> null;
      case "file", "single" -> new FileLogSink(settings.path());
      case "daily" -> new DailyFileLogSink(settings.path(), settings.dailyDays());
      case "stack" -> {
        java.util.List<LogSink> list = new java.util.ArrayList<>();
        for (String member : settings.stack()) {
          if (!member.equals("stack")) {
            LogSink s = sinkForChannel(member, settings);
            if (s != null) {
              list.add(s);
            }
          }
        }
        yield list.isEmpty() ? null : new StackLogSink(list);
      }
      default -> new StreamLogSink(new FileOutputStream(FileDescriptor.err));
    };
  }
}
