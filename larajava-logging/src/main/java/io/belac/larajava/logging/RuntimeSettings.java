package io.belac.larajava.logging;

import io.belac.larajava.config.Env;
import java.nio.file.Path;
import java.time.InstantSource;

/// Reads the `LOG_*` variables, once, when this class is first used: `.env` in the working
/// directory under the process environment, as the application reads its own.
///
/// It is a class of its own because of native images. Netty creates its loggers while an
/// image is being built, so the rest of this package is initialised then, on the build
/// machine. This class is left for the program's own start, which is when the environment
/// that matters can be read.
final class RuntimeSettings {

  static {
    LogSettings settings;
    try {
      settings = LogSettings.from(Env.load(Path.of("").toAbsolutePath()));
    } catch (RuntimeException e) {
      settings = LogSettings.defaults();
    }
    LarajavaLoggingProvider.factory().configure(settings, null, InstantSource.system());
  }

  private RuntimeSettings() {}

  /// Does nothing but make sure the variables have been read. Not while a native image is
  /// being built: GraalVM sets this property to `buildtime` then and to `runtime` in the
  /// built program. It is read on every call, never kept in a constant, because a constant
  /// would be fixed at its build-time value.
  static void load() {
    if (!"buildtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"))) {
      touch();
    }
  }

  private static void touch() {}
}
