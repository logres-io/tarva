package io.belac.larajava.logging;

import org.jspecify.annotations.Nullable;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.event.LoggingEvent;
import org.slf4j.helpers.LegacyAbstractLogger;
import org.slf4j.helpers.MessageFormatter;
import org.slf4j.spi.LoggingEventAware;

/// One named logger. Whether a level is on is one integer comparison; everything else happens
/// only for an event that will be written.
final class LarajavaLogger extends LegacyAbstractLogger implements LoggingEventAware {

  private static final long serialVersionUID = 1L;

  private final transient LarajavaLoggerFactory factory;
  private volatile int threshold;

  LarajavaLogger(String name, LarajavaLoggerFactory factory, int threshold) {
    this.name = name;
    this.factory = factory;
    this.threshold = threshold;
  }

  void threshold(int newThreshold) {
    this.threshold = newThreshold;
  }

  @Override
  public boolean isTraceEnabled() {
    return Level.TRACE.toInt() >= threshold;
  }

  @Override
  public boolean isDebugEnabled() {
    return Level.DEBUG.toInt() >= threshold;
  }

  @Override
  public boolean isInfoEnabled() {
    return Level.INFO.toInt() >= threshold;
  }

  @Override
  public boolean isWarnEnabled() {
    return Level.WARN.toInt() >= threshold;
  }

  @Override
  public boolean isErrorEnabled() {
    return Level.ERROR.toInt() >= threshold;
  }

  @Override
  protected @Nullable String getFullyQualifiedCallerName() {
    return null;
  }

  @Override
  protected void handleNormalizedLoggingCall(
      Level level,
      @Nullable Marker marker,
      @Nullable String messagePattern,
      Object @Nullable [] arguments,
      @Nullable Throwable throwable) {
    String message =
        arguments == null || arguments.length == 0
            ? messagePattern
            : MessageFormatter.basicArrayFormat(messagePattern, arguments);
    factory.writer().write(level, name, message, null, throwable);
  }

  /// The fluent API (`atInfo().addKeyValue(…).log()`) arrives here with its pairs kept apart
  /// from the message.
  @Override
  public void log(LoggingEvent event) {
    if (event.getLevel().toInt() < threshold) {
      return;
    }
    Object[] arguments = event.getArgumentArray();
    String message =
        arguments == null || arguments.length == 0
            ? event.getMessage()
            : MessageFormatter.basicArrayFormat(event.getMessage(), arguments);
    factory.writer().write(event.getLevel(), name, message, event.getKeyValuePairs(), event.getThrowable());
  }
}
