package dev.tarva.database.auth;

import dev.tarva.auth.PasswordTokenEntry;
import dev.tarva.auth.PasswordTokenStore;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.Values;
import dev.tarva.database.schema.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Database-backed [PasswordTokenStore] persisting hashed password-reset tokens in
/// `password_reset_tokens` for multi-instance production deployments.
public final class DatabasePasswordTokenStore implements PasswordTokenStore {

  public static final String DEFAULT_TABLE = "password_reset_tokens";

  private final @Nullable Database db;
  private final String table;

  public DatabasePasswordTokenStore() {
    this(null, DEFAULT_TABLE);
  }

  public DatabasePasswordTokenStore(Database db) {
    this(db, DEFAULT_TABLE);
  }

  public DatabasePasswordTokenStore(@Nullable Database db, String table) {
    this.db = db;
    this.table = table;
  }

  /// Creates the `password_reset_tokens` table on the bound database.
  public static void createTable() {
    createTable(DEFAULT_TABLE);
  }

  public static void createTable(String table) {
    Schema.create(table, t -> {
      t.string("email").primary();
      t.string("token_hash");
      t.timestamp("created_at");
    });
  }

  @Override
  public void put(String email, PasswordTokenEntry entry) {
    Database conn = conn();
    conn.table(table).whereEq("email", email).delete();
    conn.table(table).insert(Values.of(
        "email", email,
        "token_hash", entry.tokenHash(),
        "created_at", entry.createdAt()));
  }

  @Override
  public @Nullable PasswordTokenEntry find(String email) {
    List<PasswordTokenEntry> rows = conn().table(table)
        .select("token_hash", "created_at")
        .whereEq("email", email)
        .limit(1)
        .get(row -> new PasswordTokenEntry(row.string("token_hash"), row.instant("created_at")));
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public void delete(String email) {
    conn().table(table).whereEq("email", email).delete();
  }

  @Override
  public boolean consume(String email, PasswordTokenEntry entry) {
    return conn().table(table)
        .whereEq("email", email)
        .whereEq("token_hash", entry.tokenHash())
        .delete() > 0;
  }

  private Database conn() {
    return db != null ? db : DB.connection();
  }
}
