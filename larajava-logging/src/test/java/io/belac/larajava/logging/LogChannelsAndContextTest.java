package io.belac.larajava.logging;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.context.Context;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.event.Level;

final class LogChannelsAndContextTest {

  @Test
  void textAndJsonWritersAutomaticallyEmitVisibleContextOnly() {
    Instant now = Instant.parse("2026-06-15T12:00:00Z");
    ByteArrayOutputStream textBuf = new ByteArrayOutputStream();
    LogWriter textWriter =
        new LogWriter(
            new StreamLogSink(new PrintStream(textBuf, true, StandardCharsets.UTF_8)),
            false,
            InstantSource.fixed(now));

    ByteArrayOutputStream jsonBuf = new ByteArrayOutputStream();
    LogWriter jsonWriter =
        new LogWriter(
            new StreamLogSink(new PrintStream(jsonBuf, true, StandardCharsets.UTF_8)),
            true,
            InstantSource.fixed(now));

    Context.scope(
        () -> {
          Context.add("trace_id", "tr-999");
          Context.addHidden("secret_key", "must-not-leak");
          textWriter.write(Level.INFO, "app.Orders", "order created", List.of(), null);
          jsonWriter.write(Level.INFO, "app.Orders", "order created", List.of(), null);
        });

    String textLine = textBuf.toString(StandardCharsets.UTF_8);
    assertThat(textLine)
        .contains("trace_id=tr-999")
        .doesNotContain("secret_key")
        .doesNotContain("must-not-leak");

    String jsonLine = jsonBuf.toString(StandardCharsets.UTF_8);
    assertThat(jsonLine)
        .contains("\"trace_id\":\"tr-999\"")
        .doesNotContain("secret_key")
        .doesNotContain("must-not-leak");
  }

  @Test
  void fileDailyAndStackChannelsWriteAndPrune(@TempDir Path dir) throws Exception {
    Instant now = Instant.parse("2026-06-15T10:00:00Z");
    Path singleFile = dir.resolve("app.log");
    LogSettings singleSettings =
        LogSettings.from(
            Env.of(
                Map.of(
                    "LOG_CHANNEL", "single",
                    "LOG_PATH", singleFile.toString())));
    assertThat(singleSettings.channel()).isEqualTo("single");
    assertThat(singleSettings.path()).isEqualTo(singleFile);

    FileLogSink singleSink = new FileLogSink(singleFile);
    singleSink.write("line-one\n".getBytes(StandardCharsets.UTF_8), now);
    assertThat(Files.readString(singleFile)).isEqualTo("line-one\n");

    // Daily rotation & retention pruning
    Path dailyBase = dir.resolve("daily/larajava.log");
    Files.createDirectories(dailyBase.getParent());
    Files.writeString(dailyBase.getParent().resolve("larajava-2026-06-01.log"), "old\n");
    Files.writeString(dailyBase.getParent().resolve("larajava-2026-06-14.log"), "recent\n");

    DailyFileLogSink daily = new DailyFileLogSink(dailyBase, 7);
    daily.write("today\n".getBytes(StandardCharsets.UTF_8), now);

    assertThat(dailyBase.getParent().resolve("larajava-2026-06-15.log")).exists();
    assertThat(dailyBase.getParent().resolve("larajava-2026-06-14.log")).exists();
    assertThat(dailyBase.getParent().resolve("larajava-2026-06-01.log")).doesNotExist();

    // Stack channel fans out to multiple sinks
    Path stackFile = dir.resolve("stack.log");
    ByteArrayOutputStream mem = new ByteArrayOutputStream();
    StackLogSink stack =
        new StackLogSink(
            List.of(
                new StreamLogSink(new PrintStream(mem, true, StandardCharsets.UTF_8)),
                new FileLogSink(stackFile)));
    stack.write("fanout\n".getBytes(StandardCharsets.UTF_8), now);
    assertThat(mem.toString(StandardCharsets.UTF_8)).isEqualTo("fanout\n");
    assertThat(Files.readString(stackFile)).isEqualTo("fanout\n");
  }
}
