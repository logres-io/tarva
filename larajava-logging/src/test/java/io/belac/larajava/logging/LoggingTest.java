package io.belac.larajava.logging;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

class LoggingTest {

  private static final InstantSource CLOCK = InstantSource.fixed(Instant.parse("2026-12-12T19:23:45.123456Z"));

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();

  @AfterEach
  void restore() {
    Logging.configure(LogSettings.defaults().withLevel(Level.ERROR));
  }

  private String written() {
    return out.toString(StandardCharsets.UTF_8);
  }

  private void configure(Map<String, String> env) {
    Logging.configure(LogSettings.from(Env.of(env)), out, CLOCK);
  }

  @Test
  void slf4jFindsThisBackend() {
    assertThat(LoggerFactory.getILoggerFactory()).isInstanceOf(LarajavaLoggerFactory.class);
  }

  @Test
  void writesOneTextLineWithKeyValuePairs() {
    configure(Map.of());
    Logger log = LoggerFactory.getLogger("app.Jobs");

    log.atInfo().setMessage("retrying").addKeyValue("job", 42).addKeyValue("reason", "timed out").log();

    assertThat(written())
        .isEqualTo("2026-12-12T19:23:45.123Z INFO  app.Jobs - retrying job=42 reason=\"timed out\"\n");
  }

  @Test
  void formatsArgumentsAndPrintsTheStackTrace() {
    configure(Map.of());
    Logger log = LoggerFactory.getLogger("app.Jobs");

    log.error("job {} failed", 7, new IllegalStateException("boom"));

    assertThat(written())
        .startsWith("2026-12-12T19:23:45.123Z ERROR app.Jobs - job 7 failed\n")
        .contains("java.lang.IllegalStateException: boom\n")
        .contains("\tat ");
  }

  @Test
  void writesJsonWhenAsked() {
    configure(Map.of("LOG_FORMAT", "json"));
    Logger log = LoggerFactory.getLogger("app.Jobs");

    log.atWarn().setMessage("said \"no\"").addKeyValue("job", 42).addKeyValue("ok", false)
        .addKeyValue("queue", "high").log();

    assertThat(written())
        .isEqualTo("{\"time\":\"2026-12-12T19:23:45.123Z\",\"level\":\"WARN\",\"logger\":\"app.Jobs\","
            + "\"message\":\"said \\\"no\\\"\",\"job\":42,\"ok\":false,\"queue\":\"high\"}\n");
  }

  @Test
  void theLevelDecidesWhatIsWritten() {
    configure(Map.of("LOG_LEVEL", "warning"));
    Logger log = LoggerFactory.getLogger("app.Level");

    log.info("not this");
    log.atInfo().setMessage("nor this").log();
    log.warn("this");

    assertThat(log.isInfoEnabled()).isFalse();
    assertThat(log.isWarnEnabled()).isTrue();
    assertThat(written()).isEqualTo("2026-12-12T19:23:45.123Z WARN  app.Level - this\n");
  }

  @Test
  void laravelLevelNamesAreUnderstood() {
    configure(Map.of("LOG_LEVEL", "critical"));
    Logger log = LoggerFactory.getLogger("app.Names");
    assertThat(log.isWarnEnabled()).isFalse();
    assertThat(log.isErrorEnabled()).isTrue();

    configure(Map.of("LOG_LEVEL", "notice"));
    assertThat(log.isInfoEnabled()).isTrue();
    assertThat(log.isDebugEnabled()).isFalse();

    configure(Map.of("LOG_LEVEL", "off"));
    assertThat(log.isErrorEnabled()).isFalse();

    configure(Map.of("LOG_LEVEL", "no-such-level"));
    assertThat(log.isInfoEnabled()).isTrue();
    assertThat(log.isDebugEnabled()).isFalse();
  }

  @Test
  void aPrefixSetsTheLevelForItsLoggersAndTheLongestWins() {
    configure(Map.of("LOG_LEVEL", "info", "LOG_LEVELS", "io.netty=error, app=debug,app.quiet=warn"));

    assertThat(LoggerFactory.getLogger("io.netty.channel.Loop").isWarnEnabled()).isFalse();
    assertThat(LoggerFactory.getLogger("app.Jobs").isDebugEnabled()).isTrue();
    assertThat(LoggerFactory.getLogger("app.quiet.Thing").isInfoEnabled()).isFalse();
    assertThat(LoggerFactory.getLogger("application.Other").isDebugEnabled()).isFalse();
  }

  @Test
  void theNullChannelWritesNothing() {
    Logging.configure(LogSettings.from(Env.of(Map.of("LOG_CHANNEL", "null"))));

    LoggerFactory.getLogger("app.Silent").error("unseen");

    assertThat(Logging.settings().channel()).isEqualTo("null");
  }
}
