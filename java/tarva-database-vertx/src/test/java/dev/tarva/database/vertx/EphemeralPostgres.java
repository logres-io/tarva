package dev.tarva.database.vertx;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/// Manages an ephemeral Docker PostgreSQL 18 container for live integration tests and benchmarks,
/// or connects to an externally supplied `TARVA_TEST_PG_URL` when set.
final class EphemeralPostgres implements AutoCloseable {

  private final String url;
  private final @Nullable String containerId;

  private EphemeralPostgres(String url, @Nullable String containerId) {
    this.url = url;
    this.containerId = containerId;
  }

  static @Nullable EphemeralPostgres startIfAvailable() {
    String envUrl = System.getenv("TARVA_TEST_PG_URL");
    if (envUrl != null && !envUrl.isBlank()) {
      return new EphemeralPostgres(envUrl.strip(), null);
    }
    if (!isDockerAvailable()) {
      return null;
    }
    try {
      String containerId = exec(List.of(
          "docker", "run", "--rm", "-d",
          "-p", "127.0.0.1::5432",
          "-e", "POSTGRES_USER=tarva",
          "-e", "POSTGRES_PASSWORD=tarva",
          "-e", "POSTGRES_DB=tarva",
          "postgres:18-alpine",
          "-c", "fsync=off",
          "-c", "synchronous_commit=off",
          "-c", "full_page_writes=off")).strip();

      String portLine = exec(List.of("docker", "port", containerId, "5432/tcp")).strip();
      int colon = portLine.lastIndexOf(':');
      int port = Integer.parseInt(portLine.substring(colon + 1).strip());

      waitForReady(containerId, port);
      String url = "postgres://tarva:tarva@127.0.0.1:" + port + "/tarva";
      return new EphemeralPostgres(url, containerId);
    } catch (Exception e) {
      throw new IllegalStateException("Failed to start ephemeral PostgreSQL container", e);
    }
  }

  String url() {
    return url;
  }

  private static boolean isDockerAvailable() {
    try {
      Process p = new ProcessBuilder("docker", "info", "--format", "{{.ServerVersion}}")
          .redirectErrorStream(true)
          .start();
      boolean finished = p.waitFor(5, TimeUnit.SECONDS);
      return finished && p.exitValue() == 0;
    } catch (Exception e) {
      return false;
    }
  }

  private static void waitForReady(String containerId, int port) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (System.nanoTime() < deadline) {
      try (Socket ignored = new Socket("127.0.0.1", port)) {
        Process p = new ProcessBuilder(
            "docker", "exec", containerId, "pg_isready", "-U", "tarva", "-d", "tarva")
            .redirectErrorStream(true)
            .start();
        if (p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0) {
          // pg_isready succeeds once during initdb and again after the final restart; verify a real
          // SQL round-trip through psql so clients don't race the initdb restart.
          Process sql = new ProcessBuilder(
              "docker", "exec", containerId,
              "psql", "-U", "tarva", "-d", "tarva", "-tAc", "select 1")
              .redirectErrorStream(true)
              .start();
          if (sql.waitFor(3, TimeUnit.SECONDS) && sql.exitValue() == 0) {
            return;
          }
        }
      } catch (IOException ignored) {
        // Not accepting connections yet.
      }
      Thread.sleep(150);
    }
    throw new IllegalStateException("PostgreSQL container did not become ready within 30s");
  }

  /// Runs `cmd` and returns its stdout. Stderr is kept apart: `docker run` reports an image pull
  /// there ("Unable to find image ... locally"), which must not end up in the container id.
  private static String exec(List<String> cmd) throws IOException, InterruptedException {
    Path stderr = Files.createTempFile("tarva-docker", ".err");
    try {
      Process p = new ProcessBuilder(cmd).redirectError(stderr.toFile()).start();
      String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      if (!p.waitFor(120, TimeUnit.SECONDS) || p.exitValue() != 0) {
        throw new IllegalStateException(
            "Command failed " + cmd + ": " + out + Files.readString(stderr));
      }
      return out;
    } finally {
      Files.deleteIfExists(stderr);
    }
  }

  @Override
  public void close() {
    if (containerId != null) {
      try {
        new ProcessBuilder("docker", "rm", "-f", containerId)
            .redirectErrorStream(true)
            .start()
            .waitFor(10, TimeUnit.SECONDS);
      } catch (Exception ignored) {
        // Best-effort cleanup of ephemeral container.
      }
    }
  }
}
