package dev.tarva.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProcessEdgeCasesTest {

  @Test
  void idleTimeoutAllowsActiveChatterAndKillsSilentProcesses() {
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      app.run(() -> {
        // Active process emitting output every 60ms survives 250ms idleTimeout for > 300ms total
        ProcessResult chatty = Processes.timeout(Duration.ofSeconds(5))
            .idleTimeout(Duration.ofMillis(250))
            .shell("for i in 1 2 3 4 5; do echo tick-$i; sleep 0.06; done");
        assertThat(chatty.successful()).isTrue();
        assertThat(chatty.output()).contains("tick-1").contains("tick-5");

        // Silent process after initial output triggers idleTimeout with isIdle == true
        assertThatThrownBy(() -> Processes.timeout(Duration.ofSeconds(10))
            .idleTimeout(Duration.ofMillis(120))
            .shell("echo boot; sleep 10"))
            .isInstanceOf(ProcessTimeoutException.class)
            .satisfies(e -> {
              ProcessTimeoutException pte = (ProcessTimeoutException) e;
              assertThat(pte.isIdle()).isTrue();
              assertThat(pte.result().seeInOutput("boot")).isTrue();
            });
      });
    }
  }

  @Test
  void withoutInheritingEnvAndUnsetEnvControlChildEnvironmentVariables() {
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      app.run(() -> {
        // withoutInheritingEnv clears parent env (e.g. HOME/PATH) and keeps only explicit vars
        ProcessResult clean = Processes.withoutInheritingEnv()
            .env("ONLY_VAR", "tarva-isolated")
            .run("/usr/bin/env");
        assertThat(clean.successful()).isTrue();
        assertThat(clean.output()).contains("ONLY_VAR=tarva-isolated");
        assertThat(clean.output()).doesNotContain("HOME=");

        // unsetEnv removes a specific inherited variable while keeping explicit and other vars
        ProcessResult unset = Processes.unsetEnv("HOME")
            .env("CUSTOM_FLAG", "enabled")
            .shell("printf 'home=%s|flag=%s' \"${HOME:-MISSING}\" \"$CUSTOM_FLAG\"");
        assertThat(unset.successful()).isTrue();
        assertThat(unset.output()).isEqualTo("home=MISSING|flag=enabled");
      });
    }
  }

  @Test
  void inputPipesTextAndBinaryStdinToChildProcess() {
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      app.run(() -> {
        // Text stdin transformation
        ProcessResult upper = Processes.input("hello tarva\nsecond line\n")
            .run("tr", "a-z", "A-Z");
        assertThat(upper.successful()).isTrue();
        assertThat(upper.output()).isEqualTo("HELLO TARVA\nSECOND LINE\n");

        // Binary byte[] stdin length verification
        byte[] payload = new byte[] {0, 1, 2, 13, 10, (byte) 0xFF, 42};
        ProcessResult count = Processes.input(payload).run("wc", "-c");
        assertThat(count.successful()).isTrue();
        assertThat(count.output().strip()).isEqualTo(Integer.toString(payload.length));
      });
    }
  }

  @Test
  void asyncStartWaitUntilAndStopHandleMatchTimeoutEarlyExitAndCleanup() {
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      app.run(() -> {
        // 1. waitUntil matches expected output, then stop() terminates running process
        RunningProcess server = Processes.forever()
            .startShell("echo BOOTING; sleep 0.05; echo LISTENING; sleep 30");
        try {
          assertThat(server.isAlive()).isTrue();
          assertThat(server.waitUntil(Duration.ofSeconds(2), chunk -> chunk.contains("LISTENING")))
              .isTrue();
        } finally {
          ProcessResult stopped = server.stop(Duration.ofMillis(150));
          assertThat(server.isAlive()).isFalse();
          assertThat(stopped.output()).contains("LISTENING");
        }

        // 2. waitUntil returns false when process exits without producing matching output
        RunningProcess shortLived = Processes.forever().startShell("echo nope");
        assertThat(shortLived.waitUntil(Duration.ofSeconds(1), chunk -> chunk.contains("READY")))
            .isFalse();
        assertThat(shortLived.waitForResult().successful()).isTrue();

        // 3. waitUntil returns false when maxWait expires before output arrives
        RunningProcess silent = Processes.forever().startShell("sleep 10");
        try {
          assertThat(silent.waitUntil(Duration.ofMillis(100), chunk -> chunk.contains("NEVER")))
              .isFalse();
        } finally {
          silent.stop(Duration.ofMillis(100));
          assertThat(silent.isAlive()).isFalse();
        }
      });
    }
  }

  @Test
  void totalTimeoutCleansUpSpawnedChildProcessTree(@TempDir Path dir) throws Exception {
    Path pidFile = dir.resolve("child.pid");
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      app.run(() -> {
        assertThatThrownBy(() -> Processes.timeout(Duration.ofMillis(200))
            .shell("sleep 30 & echo $! > '" + pidFile + "'; wait"))
            .isInstanceOf(ProcessTimeoutException.class)
            .satisfies(e -> assertThat(((ProcessTimeoutException) e).isIdle()).isFalse());
      });
    }

    // If the child wrote its PID before the parent timed out, verify destroyTree killed it too
    if (Files.exists(pidFile)) {
      String rawPid = Files.readString(pidFile, StandardCharsets.UTF_8).strip();
      if (!rawPid.isEmpty()) {
        long childPid = Long.parseLong(rawPid);
        Optional<ProcessHandle> handle = ProcessHandle.of(childPid);
        if (handle.isPresent()) {
          // Wait briefly for OS reap after SIGKILL
          long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
          while (handle.get().isAlive() && System.nanoTime() < deadline) {
            Thread.sleep(20);
          }
          assertThat(handle.get().isAlive()).isFalse();
        }
      }
    }
  }
}
