package io.belac.larajava.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.http.ValidateSignature;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SignedUrlTest {

  @Test
  void signsVerifiesExpiresAndRotatesKeysForSignedRoutes() throws Exception {
    String oldKey = Encrypter.generateKey();
    String newKey = Encrypter.generateKey();
    MutableClock clock = MutableClock.startingAtEpochOf2026();

    Application app = Application.configure(Env.of(Map.of(
            "APP_KEY", newKey,
            "APP_PREVIOUS_KEYS", oldKey,
            "APP_URL", "http://localhost")))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withRouting(r -> {
          r.get("/unsubscribe/{user}", req -> Response.text("unsub:" + req.param("user")))
              .name("unsubscribe")
              .middleware(ValidateSignature.INSTANCE);
          r.get("/download/{id}", req -> Response.text("file:" + req.param("id")))
              .name("download")
              .middleware(ValidateSignature.INSTANCE);
        })
        .build();

    try {
      TestClient client = TestClient.of(app);
      String signed = app.call(() -> Urls.signedRoute("unsubscribe", "user", 42));
      URI uri = URI.create(signed);
      String target = uri.getRawPath() + "?" + uri.getRawQuery();

      client.get(target).assertOk().assertSee("unsub:42");
      // Tampered parameter fails with 403.
      client.get(target.replace("/42?", "/99?")).assertForbidden();
      // Missing signature fails with 403.
      client.get("/unsubscribe/42").assertForbidden();

      // Temporary signed URL works before expiry and fails after.
      String temp = app.call(() -> Urls.temporarySignedRoute(
          "download", Duration.ofMinutes(30), "id", 7));
      URI tempUri = URI.create(temp);
      String tempTarget = tempUri.getRawPath() + "?" + tempUri.getRawQuery();
      client.get(tempTarget).assertOk().assertSee("file:7");
      clock.advance(Duration.ofMinutes(31));
      client.get(tempTarget).assertForbidden();

      // Reserved query names are rejected.
      assertThatThrownBy(() -> app.call(() -> Urls.signedRoute("unsubscribe", "user", 1, "signature", "x")))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> app.call(() -> Urls.signedRoute("unsubscribe", "user", 1, "expires", "1")))
          .isInstanceOf(IllegalArgumentException.class);

      // A URL signed with APP_PREVIOUS_KEYS still verifies after key rotation!
      Application oldApp = Application.configure(Env.of(Map.of(
              "APP_KEY", oldKey, "APP_URL", "http://localhost")))
          .withServices(Encrypter.KEY, Encrypter::boot)
          .withRouting(r -> r.get("/unsubscribe/{user}", req -> Response.text("ok"))
              .name("unsubscribe"))
          .build();
      try {
        String oldSigned = oldApp.call(() -> Urls.signedRoute("unsubscribe", "user", 5));
        URI oldUri = URI.create(oldSigned);
        client.get(oldUri.getRawPath() + "?" + oldUri.getRawQuery()).assertOk().assertSee("unsub:5");
      } finally {
        oldApp.close();
      }
    } finally {
      app.close();
    }
  }
}
