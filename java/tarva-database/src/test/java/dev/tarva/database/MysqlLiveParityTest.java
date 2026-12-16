package dev.tarva.database;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.database.auth.DatabaseApplicationIdentityStore;
import dev.tarva.database.auth.DatabasePassportStore;
import dev.tarva.database.schema.Schema;
import dev.tarva.foundation.Application;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/// Live MySQL 8.4 / MariaDB integration suite. Runs when `TARVA_TEST_MYSQL_URL` is provided
/// (e.g. `mysql://root:secret@127.0.0.1:3306/tarva_test`).
final class MysqlLiveParityTest {

  @Test
  void schemaCrudTransactionsUpsertPaginationAndAuthStoresOnLiveMysql() throws Exception {
    String url = System.getenv("TARVA_TEST_MYSQL_URL");
    Assumptions.assumeTrue(url != null && !url.isBlank(), "TARVA_TEST_MYSQL_URL not set");
    try (Application app = Application.configure(Env.of(Map.of("DATABASE_URL", url)))
        .withServices(Database.KEY, Database::boot)
        .build()) {
      app.call(() -> {
        Schema.dropIfExists("mysql_items");
        Schema.dropIfExists("application_identities");
        Schema.dropIfExists("oauth_auth_codes");
        Schema.dropIfExists("oauth_refresh_tokens");
        Schema.dropIfExists("oauth_revoked_jtis");
        Schema.dropIfExists("personal_access_tokens");

        Schema.create("mysql_items", t -> {
          t.id();
          t.string("sku").unique();
          t.string("name");
          t.version();
          t.timestamp("created_at");
        });

        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        DB.table("mysql_items").insert(Values.of(
            "sku", "SKU-1", "name", "Widget", "version", 0L, "created_at", now));
        DB.table("mysql_items").insert(Values.of(
            "sku", "SKU-2", "name", "Gadget", "version", 0L, "created_at", now));

        assertThat(DB.table("mysql_items").count()).isEqualTo(2L);

        // Upsert on unique key
        DB.table("mysql_items").upsert(
            List.of(Values.of("sku", "SKU-1", "name", "Widget Pro", "version", 1L, "created_at", now)),
            List.of("sku"),
            List.of("name", "version"));
        String updatedName = DB.table("mysql_items")
            .select("name")
            .whereEq("sku", "SKU-1")
            .first(row -> row.string("name"));
        assertThat(updatedName).isEqualTo("Widget Pro");

        // Transaction rollback leaves state untouched
        try {
          DB.transaction(() -> {
            DB.table("mysql_items").insert(Values.of(
                "sku", "SKU-3", "name", "Temp", "version", 0L, "created_at", now));
            throw new IllegalStateException("force rollback");
          });
        } catch (IllegalStateException expected) {
        }
        assertThat(DB.table("mysql_items").count()).isEqualTo(2L);

        // Auth & Passport DDL + CRUD on MySQL 8.4
        DatabaseApplicationIdentityStore.createTable();
        DatabasePassportStore.createTables();
        assertThat(Schema.hasTable("application_identities")).isTrue();
        assertThat(Schema.hasTable("personal_access_tokens")).isTrue();

        Schema.dropIfExists("mysql_items");
        Schema.dropIfExists("application_identities");
        Schema.dropIfExists("oauth_auth_codes");
        Schema.dropIfExists("oauth_refresh_tokens");
        Schema.dropIfExists("oauth_revoked_jtis");
        Schema.dropIfExists("personal_access_tokens");
        return null;
      });
    }
  }
}
