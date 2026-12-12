package io.belac.larajava.database.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Row;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.SessionIdentity;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseSessionStoreTest {

  @Test
  void storesEncryptedSessionsInDatabaseWithMetadataGcAndMultiDeviceLogout(@TempDir Path dir) {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("sessions.db");
    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath(),
            "APP_KEY", Encrypter.generateKey(),
            "APP_ENV", "testing",
            "SESSION_DRIVER", "database",
            "SESSION_ENCRYPT", "true")))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, DatabaseSessions::boot)
        .withMiddleware(m -> m.webDefaults())
        .withRouting(r -> r.middleware("web").group(web -> {
          web.post("/login", req -> {
            req.session().setUserId(req.query("user"));
            req.session().put("role", "member");
            return Response.text("logged-in:" + req.session().id());
          });
          web.get("/me", req -> Response.text("role=" + req.session().string("role")));
          web.post("/logout-others", req -> {
            String uid = req.query("user");
            SessionManager.KEY.get().store().destroyOthers(uid, req.session().id());
            return Response.text("others-gone");
          });
        }))
        .build();

    try {
      app.run(SessionSchema::createTable);

      // Two separate browsers for the same user.
      TestClient desktop = TestClient.of(app).withHeader("User-Agent", "DesktopBrowser");
      TestClient phone = desktop.newBrowser().withHeader("User-Agent", "PhoneBrowser");

      desktop.post("/login?user=42", "").assertOk();
      phone.post("/login?user=42", "").assertOk();

      desktop.get("/me").assertOk().assertSee("role=member");
      phone.get("/me").assertOk().assertSee("role=member");

      // Inspect DB rows: metadata recorded, payload encrypted (does not contain "member").
      app.run(() -> {
        assertThat(DB.table("sessions").count()).isEqualTo(2L);
        Row row = DB.table("sessions").whereEq("user_agent", "DesktopBrowser").first(Row.class);
        assertThat(row.string("user_id")).isEqualTo("42");
        assertThat(row.string("ip_address")).isEqualTo("127.0.0.1");
        assertThat(row.string("payload")).doesNotContain("member");
      });

      // Logging out other devices keeps desktop signed in and kicks phone out.
      desktop.post("/logout-others?user=42", "").assertOk();
      desktop.get("/me").assertOk().assertSee("role=member");
      phone.get("/me").assertOk().assertSee("role=null");

      // Concurrent logout protection: writing with existing=true after destroy does not resurrect.
      app.run(() -> {
        DatabaseSessionStore store = (DatabaseSessionStore) SessionManager.KEY.get().store();
        store.write("gone-id", "payload", Duration.ofMinutes(120), SessionIdentity.EMPTY, true);
        assertThat(store.read("gone-id", Duration.ofMinutes(120))).isNull();
      });

      // Garbage collection deletes expired rows when the clock advances past SESSION_LIFETIME.
      clock.advance(Duration.ofMinutes(125));
      app.run(() -> {
        SessionManager.KEY.get().store().collectGarbage(Duration.ofMinutes(120));
        assertThat(DB.table("sessions").count()).isZero();
      });
    } finally {
      app.close();
    }
  }
}
