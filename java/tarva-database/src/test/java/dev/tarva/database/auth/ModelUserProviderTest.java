package dev.tarva.database.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.auth.Auth;
import dev.tarva.auth.AuthSession;
import dev.tarva.auth.Authenticate;
import dev.tarva.auth.EmailVerification;
import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.database.Database;
import dev.tarva.database.Values;
import dev.tarva.database.model.Models;
import dev.tarva.database.schema.Schema;
import dev.tarva.database.session.DatabaseSessions;
import dev.tarva.database.session.SessionSchema;
import dev.tarva.foundation.Application;
import dev.tarva.hash.Hash;
import dev.tarva.hash.Hasher;
import dev.tarva.http.Response;
import dev.tarva.session.SessionManager;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelUserProviderTest {

  @Test
  void authenticatesUpdatesPasswordAndVerifiesEmailAgainstRealSqliteModel(@TempDir Path dir)
      throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("auth.db");
    ModelUserProvider<AuthUser> provider = ModelUserProvider.of(AuthUser.class);

    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath(),
            "APP_KEY", Encrypter.generateKey(),
            "APP_ENV", "testing",
            "APP_URL", "http://localhost",
            "SESSION_DRIVER", "database")))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(Hasher.KEY, Hasher::boot)
        .withServices(SessionManager.KEY, DatabaseSessions::boot)
        .withMiddleware(m -> m
            .webDefaults()
            .alias("auth.session", AuthSession.of(provider))
            .alias("auth", Authenticate.INSTANCE)
            .group("web_auth", "web", "auth.session"))
        .withRouting(r -> r.middleware("web_auth").group(web -> {
          web.post("/login", req -> {
            Auth.attempt(req.query("email"), req.query("password"), true);
            return Response.text("ok");
          });
          web.middleware("auth").group(authed -> {
            authed.get("/me", req -> Response.text(
                req.user(AuthUser.class).name() + ":" + req.user(AuthUser.class).hasVerifiedEmail()));
            authed.get("/verify/{id}/{hash}", req -> {
              EmailVerification.verify(req, provider, AuthUser.class);
              return Response.text("verified");
            }).name("verification.verify");
          });
        }))
        .build();

    try {
      AuthUser created = app.call(() -> {
        SessionSchema.createTable();
        Schema.create("auth_users", table -> {
          table.id();
          table.string("name");
          table.string("email").unique();
          table.string("password");
          table.rememberToken();
          table.timestamp("email_verified_at").nullable();
          table.timestamps();
        });
        return Models.create(AuthUser.class, Values.of(
            AuthUser_.NAME, "Linus",
            AuthUser_.EMAIL, "linus@example.com",
            AuthUser_.PASSWORD, Hash.make("secret-pass").value()));
      });

      TestClient client = TestClient.of(app);
      client.post("/login?email=linus@example.com&password=secret-pass", "")
          .assertOk()
          .assertAuthenticatedAs(created)
          .assertCookiePresent(Auth.REMEMBER_COOKIE);
      client.get("/me").assertOk().assertSee("Linus:false");

      String url = app.call(() -> EmailVerification.verificationUrl(created));
      URI uri = URI.create(url);
      client.get(uri.getRawPath() + "?" + uri.getRawQuery()).assertOk().assertSee("verified");
      client.get("/me").assertOk().assertSee("Linus:true");

      AuthUser reloaded = app.call(() -> Models.find(AuthUser.class, created.id()));
      assertThat(reloaded.hasVerifiedEmail()).isTrue();
      assertThat(reloaded.rememberToken()).isNotNull();
    } finally {
      app.close();
    }
  }

  @Test
  void findsAndUpdatesUsersWithUlidKeys(@TempDir Path dir) throws Exception {
    ModelUserProvider<UlidUser> provider = ModelUserProvider.of(UlidUser.class);
    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dir.resolve("ulid.db").toAbsolutePath())))
        .withServices(Database.KEY, Database::boot)
        .build();
    try (app) {
      app.run(() -> {
        Schema.create("ulid_users", table -> {
          table.ulid("id").primary();
          table.string("email");
          table.string("password");
          table.rememberToken();
        });
        UlidUser ada = Models.create(
            UlidUser.class, Values.of("email", "ada@example.com", "password", "old"));
        Models.create(UlidUser.class, Values.of("email", "bob@example.com", "password", "old"));

        assertThat(provider.findById(ada.authIdentifier())).isEqualTo(ada);
        provider.updatePassword(ada, "new");
        provider.updateRememberToken(ada, "token");
        UlidUser saved = provider.findById(ada.authIdentifier());
        assertThat(saved.password()).isEqualTo("new");
        assertThat(saved.rememberToken()).isEqualTo("token");
        assertThat(provider.findByCredentials("bob@example.com").password()).isEqualTo("old");
        assertThat(provider.findById("not-a-ulid")).isNull();
      });
    }
  }
}
