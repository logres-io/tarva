package dev.seroni.database.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.auth.PasswordTokenEntry;
import dev.seroni.config.Env;
import dev.seroni.database.Database;
import dev.seroni.foundation.Application;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DatabasePasswordTokenStoreTest {

  @Test
  void persistsReplacesLooksUpAndDeletesPasswordResetTokensInSqlite(@TempDir Path dir) {
    try (Application app = Application.configure(
            Env.of(Map.of("DATABASE_URL", "sqlite:" + dir.resolve("test.db"))))
        .withServices(Database.KEY, Database::boot)
        .build()) {
      app.run(() -> {
        DatabasePasswordTokenStore.createTable();
        DatabasePasswordTokenStore store = new DatabasePasswordTokenStore();

        assertThat(store.find("ada@seroni.dev")).isNull();

        Instant t1 = Instant.parse("2026-06-01T10:00:00Z");
        store.put("ada@seroni.dev", new PasswordTokenEntry("hash-1", t1));
        PasswordTokenEntry found = store.find("ada@seroni.dev");
        assertThat(found).isNotNull();
        assertThat(found.tokenHash()).isEqualTo("hash-1");
        assertThat(found.createdAt()).isEqualTo(t1);

        // Second put replaces existing token cleanly
        Instant t2 = Instant.parse("2026-06-01T10:05:00Z");
        store.put("ada@seroni.dev", new PasswordTokenEntry("hash-2", t2));
        assertThat(store.find("ada@seroni.dev")).isEqualTo(new PasswordTokenEntry("hash-2", t2));

        // Delete removes token
        store.delete("ada@seroni.dev");
        assertThat(store.find("ada@seroni.dev")).isNull();
      });
    }
  }
}
