package io.belac.larajava.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProcessRunnerTest {

  @Test
  void runsRealOsProcessesWithStdinEnvDirStreamingAndTimeouts(@TempDir Path dir) {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        // Direct argv without shell interpretation
        ProcessResult echo = Processes.run("echo", "hello $HOME");
        assertThat(echo.successful()).isTrue();
        assertThat(echo.output().strip()).isEqualTo("hello $HOME");

        // Stdin passed to wc -l
        ProcessResult lines = Processes.input("Ada\nGrace\nLinus\n").run("wc", "-l");
        assertThat(lines.output().strip()).isEqualTo("3");

        // Shell with stdout + stderr + working directory + env
        ProcessResult shell = Processes.dir(dir)
            .env("MY_VAR", "larajava-rocks")
            .shell("printf '%s|%s' \"$MY_VAR\" \"$(pwd -P)\"; printf 'warn' >&2");
        assertThat(shell.successful()).isTrue();
        assertThat(shell.seeInOutput("larajava-rocks|")).isTrue();
        assertThat(shell.seeInErrorOutput("warn")).isTrue();

        // Non-zero exit throws ProcessFailedException with ensureSuccessful()
        assertThatThrownBy(() -> Processes.ensureSuccessful().shell("echo oops >&2; exit 42"))
            .isInstanceOf(ProcessFailedException.class)
            .hasMessageContaining("42")
            .hasMessageContaining("oops");

        // Quietly omits buffered output while still delivering chunks to onOutput
        List<String> chunks = new ArrayList<>();
        ProcessResult quiet = Processes.quietly()
            .onOutput(chunk -> chunks.add(chunk.kind() + ":" + chunk.text().strip()))
            .shell("echo streamed");
        assertThat(quiet.output()).isEmpty();
        assertThat(chunks).containsExactly("STDOUT:streamed");

        // Total timeout kills process and reports isIdle == false
        assertThatThrownBy(() -> Processes.timeout(Duration.ofMillis(120)).shell("sleep 5"))
            .isInstanceOf(ProcessTimeoutException.class)
            .satisfies(e -> assertThat(((ProcessTimeoutException) e).isIdle()).isFalse());

        // Idle timeout kills silent process and reports isIdle == true
        assertThatThrownBy(() -> Processes.timeout(Duration.ofSeconds(10))
            .idleTimeout(Duration.ofMillis(120))
            .shell("echo started; sleep 5"))
            .isInstanceOf(ProcessTimeoutException.class)
            .satisfies(e -> {
              ProcessTimeoutException pte = (ProcessTimeoutException) e;
              assertThat(pte.isIdle()).isTrue();
              assertThat(pte.result().seeInOutput("started")).isTrue();
            });

        // Start + waitUntil + graceful stop
        RunningProcess running = Processes.forever()
            .startShell("echo READY; sleep 10");
        try {
          assertThat(running.pid()).isGreaterThan(0);
          assertThat(running.waitUntil(Duration.ofSeconds(2), chunk -> chunk.contains("READY")))
              .isTrue();
        } finally {
          running.stop(Duration.ofMillis(200));
          assertThat(running.isAlive()).isFalse();
        }
      });
    }
  }

  @Test
  void fakesResultsSequencesFailuresCallbacksAndAssertions() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      ProcessFake fake = ProcessFake.on(app)
          .respond("git rev-parse *", ProcessFake.result("a1b2c3\n"))
          .respond("bash import.sh", ProcessFake.result(1, "Importing...\n", "No such file\n"))
          .respond("rsync *", ProcessFake.sequence(
              ProcessFake.timedOut(ProcessFake.result("partial\n")),
              ProcessFake.result("synced\n")))
          .respond("convert *", ProcessFake.failedToStart("convert: not found"))
          .respond("wc -l", ProcessFake.callback(cmd -> {
            long count = cmd.input().lines().count();
            return ProcessFake.result(count + "\n");
          }))
          .preventStrayProcesses();

      app.run(() -> {
        assertThat(Processes.run("git", "rev-parse", "HEAD").output()).isEqualTo("a1b2c3\n");

        assertThatThrownBy(() -> Processes.ensureSuccessful().run("bash", "import.sh"))
            .isInstanceOf(ProcessFailedException.class)
            .extracting(e -> ((ProcessFailedException) e).result().exitCode())
            .isEqualTo(1);

        // Sequence: timeout then success
        assertThatThrownBy(() -> Processes.run("rsync", "-av", "a", "b"))
            .isInstanceOf(ProcessTimeoutException.class)
            .satisfies(e -> assertThat(((ProcessTimeoutException) e).result().output())
                .isEqualTo("partial\n"));
        assertThat(Processes.run("rsync", "-av", "a", "b").output()).isEqualTo("synced\n");

        // Start error
        assertThatThrownBy(() -> Processes.run("convert", "a.png", "b.jpg"))
            .isInstanceOf(ProcessStartException.class)
            .hasMessageContaining("not found");

        // Callback inspecting stdin
        assertThat(Processes.input("one\ntwo\n").run("wc", "-l").output()).isEqualTo("2\n");

        // Stray process blocked
        assertThatThrownBy(() -> Processes.run("rm", "-rf", "/"))
            .isInstanceOf(StrayProcessException.class);
      });

      fake.assertRan("git rev-parse HEAD");
      fake.assertRanTimes("rsync -av a b", 2);
      fake.assertNotRan("rm -rf /");
      fake.assertRanInOrder("git rev-parse HEAD", "bash import.sh", "wc -l");
      fake.assertRanWhere(cmd -> "git".equals(cmd.program()) && cmd.args().equals(List.of("rev-parse", "HEAD")));
    }
  }
}
