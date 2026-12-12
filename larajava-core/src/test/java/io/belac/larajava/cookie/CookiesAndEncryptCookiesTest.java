package io.belac.larajava.cookie;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.CookieCodec;
import io.belac.larajava.http.Response;
import io.belac.larajava.http.SameSite;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CookiesAndEncryptCookiesTest {

  @Test
  void formatsAndParsesCookieAttributesAndReplacesSameIdentity() {
    Cookie cookie = Cookie.of("theme", "dark", Duration.ofDays(30))
        .withDomain("example.com")
        .withPath("/app")
        .withSecure(true)
        .withHttpOnly(false)
        .withSameSite(SameSite.STRICT);

    String header = cookie.toSetCookieHeader();
    assertThat(header).contains("theme=dark", "Max-Age=2592000", "Path=/app",
        "Domain=example.com", "Secure", "SameSite=Strict");
    assertThat(header).doesNotContain("HttpOnly");

    Cookie parsed = CookieCodec.parseSetCookie(header);
    assertThat(parsed).isEqualTo(cookie);

    Cookie forever = Cookie.forever("consent", "yes");
    assertThat(forever.maxAge()).isEqualTo(Duration.ofDays(400));
    assertThat(forever.httpOnly()).isTrue();
    assertThat(forever.sameSite()).isEqualTo(SameSite.LAX);

    Response response = Response.text("ok")
        .withCookie(Cookie.session("a", "1"))
        .withCookie(Cookie.session("a", "2"))
        .withCookie(Cookie.session("a", "3").withPath("/admin"));
    assertThat(response.cookies()).hasSize(2);
    assertThat(response.cookies().get(0).value()).isEqualTo("2");
    assertThat(response.cookies().get(1).value()).isEqualTo("3");
  }

  @Test
  void encryptsOutgoingCookiesDecryptsIncomingAndBlocksTamperingAndSwapping() {
    Application app = Application.configure(Env.of(Map.of("APP_KEY", Encrypter.generateKey())))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withMiddleware(m -> m
            .alias("encrypt", EncryptCookies.except("theme"))
            .group("web", "encrypt"))
        .withRouting(r -> r.middleware("web").group(web -> {
          web.get("/set", req -> Response.text("set")
              .withCookie(Cookie.session("secret_id", "42"))
              .withCookie(Cookie.session("other_id", "99"))
              .withCookie(Cookie.session("theme", "dark").withHttpOnly(false)));
          web.get("/read", req -> Response.text(
              "secret=" + req.cookie("secret_id")
                  + ",other=" + req.cookie("other_id")
                  + ",theme=" + req.cookie("theme")));
          web.post("/dismiss", req -> Response.text("bye").withoutCookie("secret_id"));
        }))
        .build();

    try {
      TestClient client = TestClient.of(app);
      TestResponse set = client.get("/set")
          .assertOk()
          .assertCookie("secret_id", "42")
          .assertCookie("theme", "dark");

      // Wire value for secret_id is encrypted; excluded theme cookie is plaintext on the wire.
      Cookie wireSecret = set.response().cookies().stream()
          .filter(c -> c.name().equals("secret_id")).findFirst().orElseThrow();
      Cookie wireTheme = set.response().cookies().stream()
          .filter(c -> c.name().equals("theme")).findFirst().orElseThrow();
      assertThat(wireSecret.value()).isNotEqualTo("42");
      assertThat(wireTheme.value()).isEqualTo("dark");

      // Next request carries the encrypted cookies and handler sees decrypted values.
      client.get("/read").assertOk().assertSee("secret=42,other=99,theme=dark");

      // Tampered cookie is silently discarded.
      client.newBrowser()
          .withRawCookie("secret_id", "tampered-value")
          .get("/read")
          .assertOk()
          .assertSee("secret=null");

      // Cookie swapping attack: sending secret_id's ciphertext under other_id must fail!
      client.newBrowser()
          .withRawCookie("other_id", wireSecret.value())
          .get("/read")
          .assertOk()
          .assertSee("other=null");

      // Deleting a cookie sends an expired Set-Cookie header.
      client.post("/dismiss", "").assertOk().assertCookieExpired("secret_id");
    } finally {
      app.close();
    }
  }
}
