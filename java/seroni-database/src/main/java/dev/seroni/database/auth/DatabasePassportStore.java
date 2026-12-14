package dev.seroni.database.auth;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.Row;
import dev.seroni.database.Values;
import dev.seroni.database.schema.Schema;
import dev.seroni.identity.PrincipalType;
import dev.seroni.json.Json;
import dev.seroni.passport.AuthCodeRecord;
import dev.seroni.passport.PassportStore;
import dev.seroni.passport.PersonalAccessTokenRecord;
import dev.seroni.passport.RefreshTokenRecord;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Production database-backed [PassportStore] persisting OAuth2 authorization codes, rotating
/// refresh tokens (with family replay tracking), revoked JTIs, and Personal Access Tokens.
public final class DatabasePassportStore implements PassportStore {

  public static final String AUTH_CODES_TABLE = "oauth_auth_codes";
  public static final String REFRESH_TOKENS_TABLE = "oauth_refresh_tokens";
  public static final String REVOKED_JTIS_TABLE = "oauth_revoked_jtis";
  public static final String PATS_TABLE = "personal_access_tokens";

  private final @Nullable Database db;

  public DatabasePassportStore() {
    this(null);
  }

  public DatabasePassportStore(@Nullable Database db) {
    this.db = db;
  }

  /// Creates all four Passport tables on the bound database.
  public static void createTables() {
    Schema.create(AUTH_CODES_TABLE, t -> {
      t.string("code_hash").primary();
      t.string("client_id");
      t.string("redirect_uri");
      t.string("subject");
      t.string("principal_type");
      t.string("tenant_id").nullable();
      t.text("scopes");
      t.text("roles");
      t.string("code_challenge_s256");
      t.timestamp("expires_at");
      t.bool("consumed");
    });

    Schema.create(REFRESH_TOKENS_TABLE, t -> {
      t.string("token_hash").primary();
      t.string("family_id").index();
      t.string("client_id");
      t.string("subject");
      t.string("principal_type");
      t.string("tenant_id").nullable();
      t.text("scopes");
      t.text("roles");
      t.timestamp("expires_at");
      t.bool("used");
      t.bool("revoked");
    });

    Schema.create(REVOKED_JTIS_TABLE, t -> {
      t.string("jti").primary();
      t.timestamp("expires_at").index();
    });

    Schema.create(PATS_TABLE, t -> {
      t.string("id").primary();
      t.string("name");
      t.string("token_hash");
      t.string("subject").index();
      t.string("principal_type");
      t.string("tenant_id").nullable();
      t.text("abilities");
      t.text("roles");
      t.timestamp("expires_at").nullable();
      t.timestamp("last_used_at").nullable();
      t.timestamp("created_at");
    });
  }

  @Override
  public void saveAuthCode(AuthCodeRecord code) {
    conn().table(AUTH_CODES_TABLE).insert(Values.of(
        "code_hash", code.codeHash(),
        "client_id", code.clientId(),
        "redirect_uri", code.redirectUri(),
        "subject", code.subject(),
        "principal_type", code.principalType().name(),
        "tenant_id", code.tenantId(),
        "scopes", Json.string(code.scopes()),
        "roles", Json.string(code.roles()),
        "code_challenge_s256", code.codeChallengeS256(),
        "expires_at", code.expiresAt(),
        "consumed", code.consumed()));
  }

  @Override
  public @Nullable AuthCodeRecord consumeAuthCode(String codeHash) {
    Database conn = conn();
    AuthCodeRecord[] result = new AuthCodeRecord[1];
    try {
      conn.transaction(() -> {
        List<AuthCodeRecord> rows = conn.table(AUTH_CODES_TABLE)
            .whereEq("code_hash", codeHash)
            .limit(1)
            .get(DatabasePassportStore::mapAuthCode);
        if (rows.isEmpty()) {
          return;
        }
        AuthCodeRecord existing = rows.getFirst();
        if (existing.consumed()) {
          result[0] = existing;
          return;
        }
        long updated = conn.table(AUTH_CODES_TABLE)
            .whereEq("code_hash", codeHash)
            .whereEq("consumed", false)
            .update(Values.of("consumed", true));
        if (updated == 1) {
          result[0] = existing;
        }
      });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("failed consuming authorization code", e);
    }
    return result[0];
  }

  @Override
  public void saveRefreshToken(RefreshTokenRecord token) {
    conn().table(REFRESH_TOKENS_TABLE).insert(Values.of(
        "token_hash", token.tokenHash(),
        "family_id", token.familyId(),
        "client_id", token.clientId(),
        "subject", token.subject(),
        "principal_type", token.principalType().name(),
        "tenant_id", token.tenantId(),
        "scopes", Json.string(token.scopes()),
        "roles", Json.string(token.roles()),
        "expires_at", token.expiresAt(),
        "used", token.used(),
        "revoked", token.revoked()));
  }

  @Override
  public @Nullable RefreshTokenRecord findRefreshToken(String tokenHash) {
    List<RefreshTokenRecord> rows = conn().table(REFRESH_TOKENS_TABLE)
        .whereEq("token_hash", tokenHash)
        .limit(1)
        .get(DatabasePassportStore::mapRefreshToken);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public void markRefreshTokenUsed(String tokenHash) {
    conn().table(REFRESH_TOKENS_TABLE)
        .whereEq("token_hash", tokenHash)
        .update(Values.of("used", true));
  }

  @Override
  public void revokeRefreshTokenFamily(String familyId) {
    conn().table(REFRESH_TOKENS_TABLE)
        .whereEq("family_id", familyId)
        .update(Values.of("revoked", true));
  }

  @Override
  public void revokeAccessTokenJti(String jti, Instant expiresAt) {
    Database conn = conn();
    try {
      conn.transaction(() -> {
        conn.table(REVOKED_JTIS_TABLE).whereEq("jti", jti).delete();
        conn.table(REVOKED_JTIS_TABLE).insert(Values.of("jti", jti, "expires_at", expiresAt));
      });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("failed revoking access token jti", e);
    }
  }

  @Override
  public boolean isAccessTokenRevoked(String jti) {
    return conn().table(REVOKED_JTIS_TABLE).whereEq("jti", jti).exists();
  }

  /// Removes expired JTI revocation rows that can no longer verify naturally.
  public long pruneExpiredRevokedJtis(Instant now) {
    return conn().table(REVOKED_JTIS_TABLE).where("expires_at", "<", now).delete();
  }

  @Override
  public void savePersonalAccessToken(PersonalAccessTokenRecord token) {
    conn().table(PATS_TABLE).insert(Values.of(
        "id", token.id(),
        "name", token.name(),
        "token_hash", token.tokenHash(),
        "subject", token.subject(),
        "principal_type", token.principalType().name(),
        "tenant_id", token.tenantId(),
        "abilities", Json.string(token.abilities()),
        "roles", Json.string(token.roles()),
        "expires_at", token.expiresAt(),
        "last_used_at", token.lastUsedAt(),
        "created_at", token.createdAt()));
  }

  @Override
  public @Nullable PersonalAccessTokenRecord findPersonalAccessToken(String id) {
    List<PersonalAccessTokenRecord> rows = conn().table(PATS_TABLE)
        .whereEq("id", id)
        .limit(1)
        .get(DatabasePassportStore::mapPat);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public void touchPersonalAccessToken(String id, Instant lastUsedAt) {
    conn().table(PATS_TABLE)
        .whereEq("id", id)
        .update(Values.of("last_used_at", lastUsedAt));
  }

  @Override
  public void revokePersonalAccessToken(String id) {
    conn().table(PATS_TABLE).whereEq("id", id).delete();
  }

  private static AuthCodeRecord mapAuthCode(Row row) {
    return new AuthCodeRecord(
        row.string("code_hash"),
        row.string("client_id"),
        row.string("redirect_uri"),
        row.string("subject"),
        PrincipalType.valueOf(row.string("principal_type")),
        row.stringOrNull("tenant_id"),
        DatabaseApplicationIdentityStore.readStringSet(row.string("scopes")),
        DatabaseApplicationIdentityStore.readStringSet(row.string("roles")),
        row.string("code_challenge_s256"),
        row.instant("expires_at"),
        row.bool("consumed"));
  }

  private static RefreshTokenRecord mapRefreshToken(Row row) {
    return new RefreshTokenRecord(
        row.string("token_hash"),
        row.string("family_id"),
        row.string("client_id"),
        row.string("subject"),
        PrincipalType.valueOf(row.string("principal_type")),
        row.stringOrNull("tenant_id"),
        DatabaseApplicationIdentityStore.readStringSet(row.string("scopes")),
        DatabaseApplicationIdentityStore.readStringSet(row.string("roles")),
        row.instant("expires_at"),
        row.bool("used"),
        row.bool("revoked"));
  }

  private static PersonalAccessTokenRecord mapPat(Row row) {
    return new PersonalAccessTokenRecord(
        row.string("id"),
        row.string("name"),
        row.string("token_hash"),
        row.string("subject"),
        PrincipalType.valueOf(row.string("principal_type")),
        row.stringOrNull("tenant_id"),
        DatabaseApplicationIdentityStore.readStringSet(row.string("abilities")),
        DatabaseApplicationIdentityStore.readStringSet(row.string("roles")),
        row.instantOrNull("expires_at"),
        row.instantOrNull("last_used_at"),
        row.instant("created_at"));
  }

  private Database conn() {
    return db != null ? db : DB.connection();
  }
}
