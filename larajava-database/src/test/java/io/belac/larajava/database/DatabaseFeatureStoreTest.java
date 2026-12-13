package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.feature.FeatureManager;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DatabaseFeatureStoreTest {

  @Test
  void persistsReadsUpdatesDeletesAndPurgesFeatureValuesInSqlite(@TempDir Path dir) {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(
                DatabaseConfig.of("sqlite:" + dir.resolve("features.db")), threads, clock)) {
      DatabaseFeatureStore store = new DatabaseFeatureStore(db).ensureTable();
      FeatureManager features = new FeatureManager(store);

      features.define("dark-mode", scope -> "user:1".equals(scope));
      features.define("pricing-tier", scope -> "pro");

      assertThat(features.active("dark-mode", "user:1")).isTrue();
      assertThat(features.active("dark-mode", "user:2")).isFalse();
      assertThat(features.value("pricing-tier", "user:1")).isEqualTo("pro");

      // Re-reading through a fresh manager backed by the same DB sees persisted overrides.
      features.activate("dark-mode", "user:2");
      FeatureManager reloaded = new FeatureManager(new DatabaseFeatureStore(db));
      assertThat(reloaded.active("dark-mode", "user:2")).isTrue();
      assertThat(reloaded.all("user:1"))
          .containsEntry("dark-mode", Boolean.TRUE)
          .containsEntry("pricing-tier", "pro");

      reloaded.forget("dark-mode", "user:2");
      assertThat(store.has("dark-mode", "user:2")).isFalse();

      reloaded.purge("dark-mode");
      assertThat(store.has("dark-mode", "user:1")).isFalse();
      assertThat(store.has("pricing-tier", "user:1")).isTrue();
    }
  }
}
