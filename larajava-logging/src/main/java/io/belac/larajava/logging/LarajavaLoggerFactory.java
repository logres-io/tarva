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
    this.writer = new LogWriter(stream(settings.channel()), settings.json(), InstantSource.system());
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
    this.writer =
        new LogWriter(out != null ? out : stream(newSettings.channel()), newSettings.json(), clock);
    loggers.forEach((name, logger) -> logger.threshold(newSettings.thresholdFor(name)));
  }

  /// The raw descriptors, not `System.err`: that one encodes and locks on its own, and tools
  /// that replace it should not swallow the log.
  private static @Nullable OutputStream stream(String channel) {
    return switch (channel) {
      case "stdout" -> new FileOutputStream(FileDescriptor.out);
      case "null" -> null;
      default -> new FileOutputStream(FileDescriptor.err);
    };
  }
}
