package io.belac.larajava.logging;

import java.io.OutputStream;
import java.time.InstantSource;

/// Changes the logging set-up while the application runs. Most applications never call it: the
/// `LOG_*` variables are read when the first logger is asked for.
///
/// ```java
/// Logging.configure(LogSettings.from(env).withJson(true));
/// ```
public final class Logging {

  private Logging() {}

  /// The settings in force.
  public static LogSettings settings() {
    RuntimeSettings.load();
    return LarajavaLoggingProvider.factory().settings();
  }

  /// Replaces the settings. Loggers already handed out follow.
  public static void configure(LogSettings settings) {
    RuntimeSettings.load();
    LarajavaLoggingProvider.factory().configure(settings, null, InstantSource.system());
  }

  /// Replaces the settings, and writes to `out` with times from `clock`: for tests, and for an
  /// application that wants its log somewhere else.
  public static void configure(LogSettings settings, OutputStream out, InstantSource clock) {
    RuntimeSettings.load();
    LarajavaLoggingProvider.factory().configure(settings, out, clock);
  }
}
