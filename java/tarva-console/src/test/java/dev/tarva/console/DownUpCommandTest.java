package dev.tarva.console;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.cache.MemoryCacheStore;
import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.CacheMaintenanceStore;
import dev.tarva.http.FileMaintenanceStore;
import dev.tarva.http.MaintenanceMode;
import dev.tarva.http.MaintenanceState;
import dev.tarva.http.MaintenanceStore;
import dev.tarva.http.Method;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DownUpCommandTest {

  @Test
  void downAndUpManageDefaultFileStoreAndCoordinateWithMiddleware(@TempDir Path projectRoot) {
    Path expectedFile = projectRoot.resolve(FileMaintenanceStore.DEFAULT_PATH);
    MaintenanceMode middleware = MaintenanceMode.fromFile(expectedFile);

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withMiddleware(m -> m.append(middleware))
        .withRouting(r -> {
          r.get("/up", req -> Response.text("healthy"));
          r.get("/hello", req -> Response.text("world"));
        })
        .build()) {
      TestConsole console = TestConsole.of(app).projectRoot(projectRoot);

      // Initially live
      assertThat(app.handle(Request.of(Method.GET, "/hello")).status()).isEqualTo(200);

      // Bring down via CLI with options
      console
          .artisan(
              "down",
              "--retry", "60",
              "--secret", "deploy-token",
              "--except", "/up,/status/*",
              "--status", "503")
          .assertSuccessful()
          .expectsOutputToContain("Application is now in maintenance mode.");

      assertThat(Files.isRegularFile(expectedFile)).isTrue();
      MaintenanceState.Payload payload =
          new FileMaintenanceStore(expectedFile).get().orElseThrow();
      assertThat(payload.retryAfter()).isEqualTo(60);
      assertThat(payload.secret()).isEqualTo("deploy-token");
      assertThat(payload.allowedPaths()).containsExactlyInAnyOrder("/up", "/status/*");
      assertThat(payload.status()).isEqualTo(503);

      // Middleware immediately sees the file written by CLI
      Response downResp = app.handle(Request.of(Method.GET, "/hello"));
      assertThat(downResp.status()).isEqualTo(503);
      assertThat(downResp.header("Retry-After")).isEqualTo("60");
      assertThat(app.handle(Request.of(Method.GET, "/up")).status()).isEqualTo(200);

      // Bring back up via CLI
      console.artisan("up")
          .assertSuccessful()
          .expectsOutputToContain("Application is now live.");
      assertThat(Files.exists(expectedFile)).isFalse();
      assertThat(app.handle(Request.of(Method.GET, "/hello")).status()).isEqualTo(200);

      // Running `up` again is idempotent
      console.artisan("up")
          .assertSuccessful()
          .expectsOutputToContain("Application is already up.");

      // Reusing the same TestConsole without flags does not leak previous flags
      console.artisan("down").assertSuccessful();
      MaintenanceState.Payload cleanPayload =
          new FileMaintenanceStore(expectedFile).get().orElseThrow();
      assertThat(cleanPayload.retryAfter()).isZero();
      assertThat(cleanPayload.secret()).isNull();
      assertThat(cleanPayload.allowedPaths()).isEmpty();
      assertThat(cleanPayload.status()).isEqualTo(503);
    }
  }

  @Test
  void downAndUpHonorExplicitPathOptionAndRejectInvalidFlags(@TempDir Path dir) {
    Path customPath = dir.resolve("custom/maintenance.json");
    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      TestConsole console = TestConsole.of(app).projectRoot(dir);

      console
          .artisan("down", "--path", customPath.toString(), "--status", "429", "--retry", "10")
          .assertSuccessful();
      assertThat(Files.isRegularFile(customPath)).isTrue();
      assertThat(new FileMaintenanceStore(customPath).get().orElseThrow().status()).isEqualTo(429);

      console.artisan("up", "--path", customPath.toString())
          .assertSuccessful()
          .expectsOutputToContain("Application is now live.");
      assertThat(Files.exists(customPath)).isFalse();

      // Validation errors return exit code 1
      console.artisan("down", "--retry", "-5").assertExitCode(1);
      console.artisan("down", "--status", "999").assertExitCode(1);
    }
  }

  @Test
  void downAndUpUseBoundMaintenanceStoreServiceWhenRegistered(@TempDir Path dir) {
    MemoryCacheStore cache =
        new MemoryCacheStore(InstantSource.fixed(Instant.parse("2026-12-16T12:00:00Z")));
    MaintenanceStore boundStore = new CacheMaintenanceStore(cache);
    MaintenanceMode middleware = MaintenanceMode.of(boundStore);

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withServices(MaintenanceStore.KEY, ctx -> boundStore)
        .withMiddleware(m -> m.append(middleware))
        .withRouting(r -> r.get("/ping", req -> Response.text("pong")))
        .build()) {
      TestConsole console = TestConsole.of(app).projectRoot(dir);

      console.artisan("down", "--retry", "30", "--secret", "cluster-key")
          .assertSuccessful();

      // No file was created on disk; state lives in the bound CacheMaintenanceStore.
      assertThat(Files.exists(dir.resolve(FileMaintenanceStore.DEFAULT_PATH))).isFalse();
      assertThat(boundStore.isDown()).isTrue();
      assertThat(boundStore.get().orElseThrow().secret()).isEqualTo("cluster-key");
      assertThat(app.handle(Request.of(Method.GET, "/ping")).status()).isEqualTo(503);

      console.artisan("up").assertSuccessful();
      assertThat(boundStore.isDown()).isFalse();
      assertThat(app.handle(Request.of(Method.GET, "/ping")).status()).isEqualTo(200);
    }
  }
}
