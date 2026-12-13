package dev.seroni.database.auth;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.Row;
import dev.seroni.database.Values;
import dev.seroni.database.schema.Schema;
import dev.seroni.identity.ApplicationIdentityStore;
import dev.seroni.identity.ApplicationPrincipal;
import dev.seroni.json.Json;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Database-backed [ApplicationIdentityStore] persisting first-class M2M [ApplicationPrincipal]s
/// (including zero-downtime dual-secret rotation hashes) in `application_identities`.
public final class DatabaseApplicationIdentityStore implements ApplicationIdentityStore {

  public static final String DEFAULT_TABLE = "application_identities";

  private final @Nullable Database db;
  private final String table;

  public DatabaseApplicationIdentityStore() {
    this(null, DEFAULT_TABLE);
  }

  public DatabaseApplicationIdentityStore(Database db) {
    this(db, DEFAULT_TABLE);
  }

  public DatabaseApplicationIdentityStore(@Nullable Database db, String table) {
    this.db = db;
    this.table = table;
  }

  public static void createTable() {
    createTable(DEFAULT_TABLE);
  }

  public static void createTable(String table) {
    Schema.create(table, t -> {
      t.string("id").primary();
      t.string("name");
      t.string("tenant_id").nullable().index();
      t.string("client_id").unique();
      t.string("client_secret_hash");
      t.string("previous_client_secret_hash").nullable();
      t.timestamp("secret_rotated_at").nullable();
      t.text("scopes");
      t.text("roles");
      t.bool("active");
      t.string("webhook_signing_algorithm");
      t.string("webhook_secret_hash").nullable();
      t.timestamp("secret_expires_at").nullable();
      t.timestamp("created_at");
    });
  }

  @Override
  public void save(ApplicationPrincipal p) {
    Database conn = conn();
    Values values = Values.of(
        "name", p.name(),
        "tenant_id", p.tenantId(),
        "client_id", p.clientId(),
        "client_secret_hash", p.clientSecretHash(),
        "previous_client_secret_hash", p.previousClientSecretHash(),
        "secret_rotated_at", p.secretRotatedAt(),
        "scopes", Json.string(p.scopes()),
        "roles", Json.string(p.roles()),
        "active", p.active(),
        "webhook_signing_algorithm", p.webhookSigningAlgorithm(),
        "webhook_secret_hash", p.webhookSecretHash(),
        "secret_expires_at", p.secretExpiresAt(),
        "created_at", p.createdAt());
    try {
      conn.transaction(() -> {
        long updated = conn.table(table).whereEq("id", p.principalId()).update(values);
        if (updated == 0) {
          conn.table(table).insert(Values.of(
              "id", p.principalId(),
              "name", p.name(),
              "tenant_id", p.tenantId(),
              "client_id", p.clientId(),
              "client_secret_hash", p.clientSecretHash(),
              "previous_client_secret_hash", p.previousClientSecretHash(),
              "secret_rotated_at", p.secretRotatedAt(),
              "scopes", Json.string(p.scopes()),
              "roles", Json.string(p.roles()),
              "active", p.active(),
              "webhook_signing_algorithm", p.webhookSigningAlgorithm(),
              "webhook_secret_hash", p.webhookSecretHash(),
              "secret_expires_at", p.secretExpiresAt(),
              "created_at", p.createdAt()));
        }
      });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("failed saving application identity", e);
    }
  }

  @Override
  public @Nullable ApplicationPrincipal findById(String id) {
    List<ApplicationPrincipal> rows = conn().table(table)
        .whereEq("id", id)
        .limit(1)
        .get(DatabaseApplicationIdentityStore::mapRow);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public @Nullable ApplicationPrincipal findByClientId(String clientId) {
    List<ApplicationPrincipal> rows = conn().table(table)
        .whereEq("client_id", clientId)
        .limit(1)
        .get(DatabaseApplicationIdentityStore::mapRow);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public List<ApplicationPrincipal> findByTenant(@Nullable String tenantId) {
    if (tenantId == null) {
      return conn().table(table)
          .whereNull("tenant_id")
          .orderBy("created_at")
          .get(DatabaseApplicationIdentityStore::mapRow);
    }
    return conn().table(table)
        .whereEq("tenant_id", tenantId)
        .orderBy("created_at")
        .get(DatabaseApplicationIdentityStore::mapRow);
  }

  @Override
  public void delete(String id) {
    conn().table(table).whereEq("id", id).delete();
  }

  private static ApplicationPrincipal mapRow(Row row) {
    return new ApplicationPrincipal(
        row.string("id"),
        row.string("name"),
        row.stringOrNull("tenant_id"),
        row.string("client_id"),
        row.string("client_secret_hash"),
        row.stringOrNull("previous_client_secret_hash"),
        row.instantOrNull("secret_rotated_at"),
        readStringSet(row.string("scopes")),
        readStringSet(row.string("roles")),
        row.bool("active"),
        row.string("webhook_signing_algorithm"),
        row.stringOrNull("webhook_secret_hash"),
        row.instantOrNull("secret_expires_at"),
        row.instant("created_at"));
  }

  static Set<String> readStringSet(String json) {
    if (json.isBlank()) {
      return Set.of();
    }
    JsonNode arr = Json.tree(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    Set<String> out = new LinkedHashSet<>();
    if (arr.isArray()) {
      for (JsonNode n : arr) {
        out.add(n.asString(""));
      }
    }
    return Set.copyOf(out);
  }

  private Database conn() {
    return db != null ? db : DB.connection();
  }
}
