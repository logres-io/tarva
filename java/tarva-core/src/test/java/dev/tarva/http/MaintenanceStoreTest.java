package dev.tarva.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.cache.MemoryCacheStore;
import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.testing.TestClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class MaintenanceStoreTest {

  @Test
  void memoryStoreStoresReadsAndDeletesPayload() {
    MemoryMaintenanceStore store = new MemoryMaintenanceStore();
    assertThat(store.isDown()).isFalse();
    assertThat(store.get()).isEmpty();

    MaintenanceState.Payload payload =
        new MaintenanceState.Payload(60, "secret-1", Set.of("/up", "/health"), 503, null);
    store.put(payload);

    assertThat(store.isDown()).isTrue();
    assertThat(store.get()).contains(payload);
    assertThat(payload.toState())
        .isEqualTo(new MaintenanceState(true, 60, "secret-1", Set.of("/up", "/health")));

    store.delete();
    assertThat(store.isDown()).isFalse();
    assertThat(store.get()).isEmpty();
  }

  @Test
  void fileStorePersistsAtomicallyCreatesParentDirsAndHandlesMinimalJson(@TempDir Path dir)
      throws Exception {
    Path downFile = dir.resolve("storage/framework/down");
    FileMaintenanceStore store = new FileMaintenanceStore(downFile);
    assertThat(store.isDown()).isFalse();
    assertThat(store.get()).isEmpty();

    MaintenanceState.Payload payload =
        new MaintenanceState.Payload(120, "let-me-in", Set.of("/up", "/status/*"), 503, "/soon");
    store.put(payload);

    assertThat(Files.isRegularFile(downFile)).isTrue();
    assertThat(store.isDown()).isTrue();
    assertThat(store.get()).contains(payload);

    // No temp files left behind after atomic move.
    try (Stream<Path> siblings = Files.list(downFile.getParent())) {
      List<String> names = siblings.map(p -> p.getFileName().toString()).toList();
      assertThat(names).containsExactly("down");
    }

    // Overwriting atomically replaces content.
    MaintenanceState.Payload updated = MaintenanceState.Payload.of(30, null, "/up");
    store.put(updated);
    assertThat(store.get()).contains(updated);

    // Minimal JSON payload defaults status to 503 and allowedPaths to empty.
    Files.writeString(downFile, "{\"retry_after\": 15}", StandardCharsets.UTF_8);
    assertThat(store.get())
        .contains(new MaintenanceState.Payload(15, null, Set.of(), 503, null));

    store.delete();
    assertThat(store.isDown()).isFalse();
    assertThat(Files.exists(downFile)).isFalse();
    // Idempotent delete.
    store.delete();
  }

  @Test
  void cacheStoreCoordinatesMaintenanceAcrossReplicas() {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-16T12:00:00Z"));
    MemoryCacheStore sharedCache = new MemoryCacheStore(clock);

    MaintenanceMode replicaA = MaintenanceMode.fromCache(sharedCache);
    MaintenanceMode replicaB = MaintenanceMode.fromCache(sharedCache);

    assertThat(replicaA.isDown()).isFalse();
    assertThat(replicaB.isDown()).isFalse();

    // Putting replica A down immediately puts replica B down via shared CacheStore.
    replicaA.down(new MaintenanceState.Payload(45, "ops-secret", Set.of("/up"), 503, null));
    assertThat(replicaB.isDown()).isTrue();

    try (Application appB = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withMiddleware(m -> m.append(replicaB))
        .withRouting(r -> {
          r.get("/up", req -> Response.text("ok"));
          r.get("/api/orders", req -> Response.json(Map.of("orders", List.of())));
        })
        .build()) {
      TestClient client = TestClient.of(appB);
      var blocked = client.withHeader("Accept", "application/json").get("/api/orders");
      blocked.assertStatus(503).assertSee("Service Unavailable");
      assertThat(blocked.header("Retry-After")).isEqualTo("45");
      client.get("/up").assertOk();

      // Bringing app up from replica A immediately restores replica B.
      replicaA.up();
      assertThat(replicaB.isDown()).isFalse();
      client.get("/api/orders").assertOk();
    }
  }

  @Test
  void maintenanceModeSupportsCustomStatusRedirectWildcardExceptAndStateFactory(@TempDir Path dir) {
    Path downFile = dir.resolve("down");
    FileMaintenanceStore fileStore = new FileMaintenanceStore(downFile);
    MaintenanceMode middleware = MaintenanceMode.fromFile(downFile);

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withMiddleware(m -> m.append(middleware))
        .withRouting(r -> {
          r.get("/home", req -> Response.text("home"));
          r.get("/maintenance", req -> Response.text("be right back"));
          r.get("/admin/health", req -> Response.text("admin-ok"));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Custom status + wildcard except
      fileStore.put(new MaintenanceState.Payload(90, null, Set.of("/admin/*"), 429, null));
      var resp = client.get("/home");
      resp.assertStatus(429);
      assertThat(resp.header("Retry-After")).isEqualTo("90");
      client.get("/admin/health").assertOk().assertSee("admin-ok");

      // Redirect option (without looping on the redirect target itself)
      fileStore.put(new MaintenanceState.Payload(30, null, Set.of(), 503, "/maintenance"));
      var redirected = client.get("/home");
      redirected.assertStatus(302);
      assertThat(redirected.header("Location")).isEqualTo("/maintenance");
      assertThat(redirected.header("Retry-After")).isEqualTo("30");
      client.get("/maintenance").assertStatus(503);
    }

    // Backward-compatible MaintenanceMode.of(MaintenanceState)
    MaintenanceMode fromActiveState =
        MaintenanceMode.of(new MaintenanceState(true, 15, "abc", Set.of("/up")));
    assertThat(fromActiveState.isDown()).isTrue();
    assertThat(fromActiveState.store().get()).isPresent();
    assertThat(fromActiveState.store().get().orElseThrow().retryAfter()).isEqualTo(15);

    MaintenanceMode fromUpState = MaintenanceMode.of(MaintenanceState.up());
    assertThat(fromUpState.isDown()).isFalse();
  }

  @Test
  void payloadValidatesArguments() {
    assertThatThrownBy(() -> new MaintenanceState.Payload(-1, null, Set.of(), 503, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new MaintenanceState.Payload(0, null, Set.of(), 99, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new MaintenanceState.Payload(0, null, Set.of(), 600, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
