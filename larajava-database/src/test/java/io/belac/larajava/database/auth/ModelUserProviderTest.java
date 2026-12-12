package io.belac.larajava.database.auth;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.auth.Auth;
import io.belac.larajava.auth.AuthSession;
import io.belac.larajava.auth.Authenticate;
import io.belac.larajava.auth.EmailVerification;
import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.database.session.DatabaseSessions;
import io.belac.larajava.database.session.SessionSchema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.hash.Hash;
import io.belac.larajava.hash.Hasher;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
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
}
