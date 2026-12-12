package io.belac.larajava.redis;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;

/// Launches an isolated ephemeral `redis-server` on a free loopback port for real integration tests.
final class EphemeralRedis implements AutoCloseable {

  private final int port;
  private final Process process;

  private EphemeralRedis(int port, Process process) {
    this.port = port;
    this.process = process;
  }

  static EphemeralRedis start(Path dataDir) throws IOException, InterruptedException {
    String binary = findRedisBinary();
    Assumptions.assumeTrue(binary != null, "redis-server binary not installed; skipping Redis test");
    int port = findFreePort();
    Files.createDirectories(dataDir);
    Process process = new ProcessBuilder(
            binary,
            "--bind", "127.0.0.1",
            "--port", Integer.toString(port),
            "--save", "",
            "--appendonly", "no",
            "--dir", dataDir.toAbsolutePath().toString())
        .redirectErrorStream(true)
        .start();

    EphemeralRedis server = new EphemeralRedis(port, process);
    RedisConfig cfg = RedisConfig.fromUrl(server.url());
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (!process.isAlive()) {
        throw new IllegalStateException("redis-server exited prematurely: " + process.exitValue());
      }
      try (RedisClient probe = RedisClient.connect(cfg)) {
        if ("PONG".equals(probe.ping())) {
          return server;
        }
      } catch (RuntimeException ignored) {
        Thread.sleep(25);
      }
    }
    server.close();
    throw new IllegalStateException("redis-server did not answer PING on port " + port);
  }

  int port() {
    return port;
  }

  String url() {
    return "redis://127.0.0.1:" + port;
  }

  @Override
  public void close() {
    process.destroy();
    try {
      if (!process.waitFor(3, TimeUnit.SECONDS)) {
        process.destroyForcibly();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
    }
  }

  private static int findFreePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      socket.setReuseAddress(true);
      return socket.getLocalPort();
    }
  }

  private static @Nullable String findRedisBinary() {
    for (String candidate : List.of(
        "/opt/homebrew/bin/redis-server",
        "/usr/local/bin/redis-server",
        "/usr/bin/redis-server")) {
      File f = new File(candidate);
      if (f.isFile() && f.canExecute()) {
        return candidate;
      }
    }
    String path = System.getenv("PATH");
    if (path != null) {
      for (String dir : path.split(File.pathSeparator)) {
        File f = new File(dir, "redis-server");
        if (f.isFile() && f.canExecute()) {
          return f.getAbsolutePath();
        }
      }
    }
    return null;
  }
}
