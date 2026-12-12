package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.DecryptException;
import io.belac.larajava.crypt.Encrypted;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.hash.Hash;
import io.belac.larajava.hash.Hasher;
import io.belac.larajava.hash.Password;
import io.belac.larajava.json.Json;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.validation.InputData;
import io.belac.larajava.validation.Validate;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RustErgonomicsDatabaseTest {

  private static Application bootApp(
      Path dbFile, MutableClock clock, String appKey, String previousKeys) {
    Map<String, String> env = new HashMap<>();
    env.put("DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath());
    env.put("APP_KEY", appKey);
    env.put("APP_ENV", "testing");
    if (previousKeys != null) {
      env.put("APP_PREVIOUS_KEYS", previousKeys);
    }
    return Application.configure(Env.of(env))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(Hasher.KEY, Hasher::boot)
        .build();
  }

  private static void createVaultTable() {
    Schema.create("vault_accounts", t -> {
      t.id();
      t.string("email").unique();
      t.string("display_name");
      t.bigInteger("score");
      t.bigInteger("threshold");
      t.string("note").nullable();
      t.timestamp("expires_at").nullable();
      t.text("api_token");
      t.text("settings").nullable();
      t.string("password");
      t.timestamps();
    });
  }

  @Test
  void typedPredicatesOrderingTemporalChecksAndPluckWorkEndToEnd(@TempDir Path dir)
      throws Exception {
    // Clock set to 2026-06-15T12:00:00Z
    Instant now = Instant.parse("2026-06-15T12:00:00Z");
    MutableClock clock = new MutableClock(now);
    Path dbFile = dir.resolve("predicates.db");
    String key = Encrypter.generateKey();

    try (Application app = bootApp(dbFile, clock, key, null)) {
      app.run(() -> {
        createVaultTable();
        // Yesterday, today-past, today-future, tomorrow
        Models.create(VaultAccount.class, Values.of(
            VaultAccount_.EMAIL, "ada@example.com",
            VaultAccount_.DISPLAY_NAME, "Ada 100%_Admin",
            VaultAccount_.SCORE, 90L,
            VaultAccount_.THRESHOLD, 50L,
            VaultAccount_.NOTE, "vip",
            VaultAccount_.EXPIRES_AT, Instant.parse("2026-06-14T23:00:00Z"),
            VaultAccount_.API_TOKEN, "tok-ada",
            VaultAccount_.SETTINGS, null,
            VaultAccount_.PASSWORD, Password.of("secret1")));
        Models.create(VaultAccount.class, Values.of(
            VaultAccount_.EMAIL, "grace@example.com",
            VaultAccount_.DISPLAY_NAME, "Grace Hopper",
            VaultAccount_.SCORE, 40L,
            VaultAccount_.THRESHOLD, 60L,
            VaultAccount_.NOTE, null,
            VaultAccount_.EXPIRES_AT, Instant.parse("2026-06-15T09:00:00Z"),
            VaultAccount_.API_TOKEN, "tok-grace",
            VaultAccount_.SETTINGS, new SecretSettings("us-east-1", true),
            VaultAccount_.PASSWORD, Password.of("secret2")));
        Models.create(VaultAccount.class, Values.of(
            VaultAccount_.EMAIL, "linus@example.com",
            VaultAccount_.DISPLAY_NAME, "Linus Torvalds",
            VaultAccount_.SCORE, 70L,
            VaultAccount_.THRESHOLD, 70L,
            VaultAccount_.NOTE, "core",
            VaultAccount_.EXPIRES_AT, Instant.parse("2026-06-15T18:00:00Z"),
            VaultAccount_.API_TOKEN, "tok-linus",
            VaultAccount_.SETTINGS, null,
            VaultAccount_.PASSWORD, Password.of("secret3")));
        Models.create(VaultAccount.class, Values.of(
            VaultAccount_.EMAIL, "margaret@example.com",
            VaultAccount_.DISPLAY_NAME, "Margaret Hamilton",
            VaultAccount_.SCORE, 100L,
            VaultAccount_.THRESHOLD, 20L,
            VaultAccount_.NOTE, "apollo",
            VaultAccount_.EXPIRES_AT, Instant.parse("2026-06-16T10:00:00Z"),
            VaultAccount_.API_TOKEN, "tok-margaret",
            VaultAccount_.SETTINGS, null,
            VaultAccount_.PASSWORD, Password.of("secret4")));

        // Column-to-column comparison + ordering + typed pluck
        List<String> aboveThreshold = Models.query(VaultAccount.class)
            .filter(VaultAccount_.score.gt(VaultAccount_.threshold))
            .orderBy(VaultAccount_.score.desc())
            .pluck(VaultAccount_.email);
        assertThat(aboveThreshold).containsExactly("margaret@example.com", "ada@example.com");

        // StringColumn escaping of literal '%' and '_'
        List<String> literalWildcard = Models.query(VaultAccount.class)
            .where(VaultAccount_.displayName.contains("100%_"))
            .pluck(VaultAccount_.email);
        assertThat(literalWildcard).containsExactly("ada@example.com");

        // startsWith / endsWith / in / notIn / between
        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.displayName.startsWith("Grace")
                .or(VaultAccount_.displayName.endsWith("Hamilton")))
            .orderBy(VaultAccount_.email.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("grace@example.com", "margaret@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.score.between(40L, 90L)
                .and(VaultAccount_.email.notIn("linus@example.com")))
            .orderBy(VaultAccount_.score.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("grace@example.com", "ada@example.com");

        // Negation (De Morgan) + EncryptedColumn isNull / isNotNull
        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.settings.isNotNull())
            .pluck(VaultAccount_.email))
            .containsExactly("grace@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.score.lt(50L).or(VaultAccount_.score.gt(95L)).not())
            .orderBy(VaultAccount_.score.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("linus@example.com", "ada@example.com");

        // TemporalColumn predicates driven by injected MutableClock
        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.expiresAt.isPast())
            .orderBy(VaultAccount_.email.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("ada@example.com", "grace@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.expiresAt.isFuture())
            .orderBy(VaultAccount_.email.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("linus@example.com", "margaret@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.expiresAt.isToday())
            .orderBy(VaultAccount_.email.asc())
            .pluck(VaultAccount_.email))
            .containsExactly("grace@example.com", "linus@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.expiresAt.isBeforeToday())
            .pluck(VaultAccount_.email))
            .containsExactly("ada@example.com");

        assertThat(Models.query(VaultAccount.class)
            .where(VaultAccount_.expiresAt.isAfterToday())
            .pluck(VaultAccount_.email))
            .containsExactly("margaret@example.com");

        // value(TypedColumn)
        String topEmail = Models.query(VaultAccount.class)
            .orderBy(VaultAccount_.score.desc())
            .value(VaultAccount_.email);
        assertThat(topEmail).isEqualTo("margaret@example.com");
      });
    }
  }

  @Test
  void encryptedAndPasswordHashColumnsEncryptRedactOmitFromJsonAndReencryptOnKeyRotation(
      @TempDir Path dir) throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("crypto.db");
    String key1 = Encrypter.generateKey();
    String key2 = Encrypter.generateKey();
    long[] accountId = new long[1];
    String[] originalCiphertext = new String[1];

    // Phase 1: create under key1
    try (Application app1 = bootApp(dbFile, clock, key1, null)) {
      app1.run(() -> {
        createVaultTable();
        VaultAccount created = Models.create(VaultAccount.class, Values.of(
            VaultAccount_.EMAIL, "vault@example.com",
            VaultAccount_.DISPLAY_NAME, "Vault User",
            VaultAccount_.SCORE, 10L,
            VaultAccount_.THRESHOLD, 5L,
            VaultAccount_.NOTE, "ok",
            VaultAccount_.API_TOKEN, "ghp_super_secret_token",
            VaultAccount_.SETTINGS, new SecretSettings("eu-west-1", true),
            VaultAccount_.PASSWORD, Password.of("hunter2!")));
        accountId[0] = created.id();

        // Raw DB columns must be encrypted / hashed, NEVER plaintext
        String rawToken = DB.table("vault_accounts").whereEq("id", created.id())
            .value(String.class, "api_token");
        String rawSettings = DB.table("vault_accounts").whereEq("id", created.id())
            .value(String.class, "settings");
        String rawPassword = DB.table("vault_accounts").whereEq("id", created.id())
            .value(String.class, "password");
        originalCiphertext[0] = rawToken;
        assertThat(rawToken).doesNotContain("ghp_super_secret_token");
        assertThat(rawSettings).doesNotContain("eu-west-1");
        assertThat(rawPassword).startsWith("$2b$").doesNotContain("hunter2!");

        // Reloading decrypts transparently
        VaultAccount loaded = Models.find(VaultAccount.class, created.id());
        assertThat(loaded.apiToken().value()).isEqualTo("ghp_super_secret_token");
        assertThat(loaded.apiToken().usesPreviousKey()).isFalse();
        assertThat(loaded.settings()).isNotNull();
        assertThat(loaded.settings().value()).isEqualTo(new SecretSettings("eu-west-1", true));
        assertThat(loaded.settings().usesPreviousKey()).isFalse();
        assertThat(Hash.check("hunter2!", loaded.password())).isTrue();

        // Redaction & JSON omission
        assertThat(loaded.apiToken().toString()).isEqualTo("Encrypted([redacted])");
        assertThat(loaded.password().toString()).isEqualTo("PasswordHash([redacted])");
        String json = Json.string(loaded);
        assertThat(json)
            .contains("\"email\":\"vault@example.com\"")
            .doesNotContain("api_token")
            .doesNotContain("ghp_super_secret_token")
            .doesNotContain("settings")
            .doesNotContain("eu-west-1")
            .doesNotContain("password")
            .doesNotContain("$2b$");
      });
    }

    // Phase 2: rotate APP_KEY to key2 with key1 in APP_PREVIOUS_KEYS -> detects & re-encrypts
    try (Application app2 = bootApp(dbFile, clock, key2, key1)) {
      app2.run(() -> {
        VaultAccount loaded = Models.find(VaultAccount.class, accountId[0]);
        assertThat(loaded.apiToken().value()).isEqualTo("ghp_super_secret_token");
        assertThat(loaded.apiToken().usesPreviousKey()).isTrue();
        assertThat(loaded.settings()).isNotNull();
        assertThat(loaded.settings().usesPreviousKey()).isTrue();

        // Models.save re-encrypts rotated columns under key2 and clears usesPreviousKey
        VaultAccount saved = Models.save(loaded);
        assertThat(saved.apiToken().usesPreviousKey()).isFalse();
        assertThat(saved.settings().usesPreviousKey()).isFalse();

        String newCiphertext = DB.table("vault_accounts").whereEq("id", accountId[0])
            .value(String.class, "api_token");
        assertThat(newCiphertext).isNotEqualTo(originalCiphertext[0]);
      });
    }

    // Phase 3: drop key1 completely -> key2 alone decrypts cleanly; tampered DB fails clearly
    try (Application app3 = bootApp(dbFile, clock, key2, null)) {
      app3.run(() -> {
        VaultAccount loaded = Models.find(VaultAccount.class, accountId[0]);
        assertThat(loaded.apiToken().value()).isEqualTo("ghp_super_secret_token");
        assertThat(loaded.apiToken().usesPreviousKey()).isFalse();
        assertThat(loaded.settings().value()).isEqualTo(new SecretSettings("eu-west-1", true));

        // Tamper with DB column -> DecryptException naming column
        DB.table("vault_accounts").whereEq("id", accountId[0])
            .update(Values.of("api_token", "corrupted-payload"));
        assertThatThrownBy(() -> Models.find(VaultAccount.class, accountId[0]))
            .isInstanceOf(DecryptException.class)
            .hasMessageContaining("api_token");
      });
    }
  }

  @Test
  void fillStructsCreateAndUpdateModelsWithOverridesTransformsAndSometimes(@TempDir Path dir)
      throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("fills.db");
    String key = Encrypter.generateKey();

    try (Application app = bootApp(dbFile, clock, key, null)) {
      app.run(() -> {
        createVaultTable();

        // Create from validated @Input(fills = VaultAccount.class) + explicit overrides
        CreateVaultAccountForm createForm = Validate.input(InputData.of(Map.of(
            "email", "  ALICE@Example.COM ",
            "name", "  Alice   Lovelace ",
            "score", 42,
            "threshold", 10,
            "note", "initial",
            "invite_tags", List.of("beta", "vip"))), CreateVaultAccountForm.class);

        VaultAccount created = Models.create(VaultAccount.class, createForm, Values.of(
            VaultAccount_.API_TOKEN, Encrypted.of("tok-alice"),
            VaultAccount_.PASSWORD, Password.of("pass1234")));

        assertThat(created.email()).isEqualTo("alice@example.com");
        assertThat(created.displayName()).isEqualTo("Alice Lovelace");
        assertThat(created.score()).isEqualTo(42L);
        assertThat(created.note()).isEqualTo("initial");
        assertThat(created.apiToken().value()).isEqualTo("tok-alice");

        // Partial update: omit display_name (Sometimes absent), set note to null, include skipped audit_reason
        Map<String, Object> patch = new HashMap<>();
        patch.put("note", null);
        patch.put("audit_reason", "user cleared note");
        UpdateVaultAccountForm patchForm = Validate.input(
            InputData.of(patch), UpdateVaultAccountForm.class);

        VaultAccount updated = Models.update(created, patchForm);
        assertThat(updated.displayName()).isEqualTo("Alice Lovelace");
        assertThat(updated.note()).isNull();

        // Update with override winning over form field
        UpdateVaultAccountForm renameForm = Validate.input(InputData.of(Map.of(
            "display_name", "  From   Form  ")), UpdateVaultAccountForm.class);
        VaultAccount overridden = Models.update(
            updated, renameForm, Values.of(VaultAccount_.DISPLAY_NAME, "Override Wins"));
        assertThat(overridden.displayName()).isEqualTo("Override Wins");
      });
    }
  }
}
