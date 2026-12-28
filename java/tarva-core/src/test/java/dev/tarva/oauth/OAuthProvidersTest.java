package dev.tarva.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.httpclient.FakeResponse;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.session.SessionManager;
import dev.tarva.session.StartSession;
import dev.tarva.testing.TestClient;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class OAuthProvidersTest {

  @Test
  void googleProviderPerformsFullPkceStateExchangeAndMapsUserProfile() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_KEY", Encrypter.generateKey(),
                        "GOOGLE_CLIENT_ID", "google-cid-1",
                        "GOOGLE_CLIENT_SECRET", "google-sec-1",
                        "GOOGLE_REDIRECT_URI", "https://app.test/auth/google/callback")))
            .withServices(Encrypter.KEY, Encrypter::boot)
            .withServices(SessionManager.KEY, SessionManager::boot)
            .withMiddleware(m -> m.append(StartSession.INSTANCE))
            .withRouting(
                r -> {
                  r.get(
                      "/auth/google",
                      req -> OAuth.driver("google")
                          .scopes("https://www.googleapis.com/auth/calendar.readonly")
                          .with(Map.of("prompt", "consent"))
                          .redirect());
                  r.get(
                      "/auth/google/callback",
                      req -> {
                        OAuthUser user = OAuth.driver("google").user(req);
                        return Response.json(
                            Map.of(
                                "provider", user.provider(),
                                "id", user.id(),
                                "name", String.valueOf(user.name()),
                                "email", String.valueOf(user.email()),
                                "avatar", String.valueOf(user.avatar()),
                                "token", user.token(),
                                "refresh", String.valueOf(user.refreshToken()),
                                "expiresIn", user.expiresIn()));
                      });
                })
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://oauth2.googleapis.com/token",
          FakeResponse.json(
              Map.of(
                  "access_token", "ya29.google_tok",
                  "refresh_token", "1//refresh_tok",
                  "expires_in", 3600)));
      http.respond(
          "https://openidconnect.googleapis.com/v1/userinfo",
          FakeResponse.json(
              Map.of(
                  "sub", "google-sub-99",
                  "name", "Grace Hopper",
                  "email", "grace@example.com",
                  "email_verified", true,
                  "picture", "https://lh3.googleusercontent.com/grace.png")));

      TestClient client = TestClient.of(app).withHeader("Host", "app.test");
      var redirect = client.get("/auth/google");
      redirect.assertStatus(302);
      String location = redirect.header("Location");
      assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
      Map<String, String> query = parseQuery(location);
      assertThat(query)
          .containsEntry("client_id", "google-cid-1")
          .containsEntry("prompt", "consent")
          .containsEntry("code_challenge_method", "S256");
      assertThat(query.get("scope")).contains("openid", "profile", "email", "calendar.readonly");

      var res = client.get("/auth/google/callback?code=g-code-1&state=" + query.get("state"));
      res.assertOk()
          .assertJsonPath("provider", "google")
          .assertJsonPath("id", "google-sub-99")
          .assertJsonPath("name", "Grace Hopper")
          .assertJsonPath("email", "grace@example.com")
          .assertJsonPath("avatar", "https://lh3.googleusercontent.com/grace.png")
          .assertJsonPath("token", "ya29.google_tok")
          .assertJsonPath("refresh", "1//refresh_tok")
          .assertJsonPath("expiresIn", 3600);
    }
  }

  @Test
  void genericOAuthProviderSupportsCustomEndpointsAndUserFromToken() throws Exception {
    GenericOAuthProvider keycloak = new GenericOAuthProvider(
        "keycloak",
        OAuthConfig.of("kc-client", "kc-secret", "https://app.test/auth/kc/callback"),
        "https://idp.acme.test/realms/main/protocol/openid-connect/auth",
        "https://idp.acme.test/realms/main/protocol/openid-connect/token",
        "https://idp.acme.test/realms/main/protocol/openid-connect/userinfo",
        List.of("openid", "email"));

    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "APP_KEY", Encrypter.generateKey())))
            .withServices(Encrypter.KEY, Encrypter::boot)
            .withServices(SessionManager.KEY, SessionManager::boot)
            .withMiddleware(m -> m.append(StartSession.INSTANCE))
            .withRouting(
                r -> {
                  r.get("/auth/kc", req -> OAuth.driver("keycloak").redirect());
                  r.get(
                      "/auth/kc/callback",
                      req -> {
                        OAuthUser user = OAuth.driver("keycloak").user(req);
                        return Response.json(
                            Map.of(
                                "provider", user.provider(),
                                "id", user.id(),
                                "nickname", String.valueOf(user.nickname()),
                                "avatar", String.valueOf(user.avatar()),
                                "email", String.valueOf(user.email())));
                      });
                })
            .build()) {
      app.run(() -> OAuthManager.KEY.get().register(keycloak));

      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://idp.acme.test/realms/main/protocol/openid-connect/token",
          FakeResponse.json(Map.of("access_token", "kc_tok_42", "expires_in", "1800")));
      http.respond(
          "https://idp.acme.test/realms/main/protocol/openid-connect/userinfo",
          FakeResponse.json(
              Map.of(
                  "id", "kc-user-7",
                  "nickname", "linus",
                  "name", "Linus",
                  "email", "linus@acme.test",
                  "email_verified", "true",
                  "avatar_url", "https://idp.acme.test/avatars/7.png")));

      TestClient client = TestClient.of(app).withHeader("Host", "app.test");
      var redirect = client.get("/auth/kc");
      redirect.assertStatus(302);
      String state = parseQuery(redirect.header("Location")).get("state");

      client.get("/auth/kc/callback?code=kc-code&state=" + state)
          .assertOk()
          .assertJsonPath("provider", "keycloak")
          .assertJsonPath("id", "kc-user-7")
          .assertJsonPath("nickname", "linus")
          .assertJsonPath("avatar", "https://idp.acme.test/avatars/7.png")
          .assertJsonPath("email", "linus@acme.test");

      // Direct userFromToken lookup
      OAuthUser direct = app.call(() -> OAuth.driver("keycloak").userFromToken("kc_tok_42"));
      assertThat(direct.id()).isEqualTo("kc-user-7");
      assertThat(direct.email()).isEqualTo("linus@acme.test");
    }
  }

  private static final OAuthConfig CONFIG = OAuthConfig.of("a", "b", "https://app.test/cb");

  private static OAuthUser userOf(OAuthProvider provider, Map<String, Object> replies) throws Exception {
    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "APP_KEY", Encrypter.generateKey())))
            .build()) {
      HttpFake http = HttpFake.on(app);
      replies.forEach((url, body) -> http.respond(url, FakeResponse.json(body)));
      return app.call(() -> provider.userFromToken("t"));
    }
  }

  @Test
  void givesGooglesAndAGenericProvidersAddressOnlyWhenItIsVerified() throws Exception {
    Map<String, OAuthProvider> providers =
        Map.of(
            "https://openidconnect.googleapis.com/v1/userinfo", new GoogleProvider(CONFIG),
            "https://idp.test/me",
                new GenericOAuthProvider(
                    "idp", CONFIG, "https://idp.test/a", "https://idp.test/t", "https://idp.test/me",
                    List.of()));
    for (Map.Entry<String, OAuthProvider> entry : providers.entrySet()) {
      for (Object claim : List.of(true, "true", false, "false", "missing")) {
        Map<String, Object> profile = new LinkedHashMap<>(Map.of("sub", "1", "email", "ada@example.com"));
        if (!claim.equals("missing")) {
          profile.put("email_verified", claim);
        }
        OAuthUser user = userOf(entry.getValue(), Map.of(entry.getKey(), profile));
        assertThat(user.email()).isEqualTo(claim.toString().equals("true") ? "ada@example.com" : null);
        assertThat(user.raw()).containsEntry("email", "ada@example.com");
      }
    }
  }

  private static Map<String, Object> listed(String email, boolean primary, boolean verified) {
    return Map.of("email", email, "primary", primary, "verified", verified);
  }

  @Test
  void givesGitHubsAddressOnlyWhenGitHubListsItAsVerified() throws Exception {
    record Case(String shown, Object emails, String expected) {}
    Map<String, Object> main = listed("main@example.com", true, true);
    Map<String, Object> old = listed("old@example.com", false, true);
    Map<String, Object> claimed = listed("claimed@example.com", true, false);
    for (Case c :
        List.of(
            new Case("public@example.com", List.of(main, listed("public@example.com", false, true)), "public@example.com"),
            new Case("public@example.com", List.of(main, listed("public@example.com", false, false)), "main@example.com"),
            new Case(null, List.of(old, main), "main@example.com"),
            new Case(null, List.of(claimed), null),
            new Case(null, List.of(claimed, old), null),
            new Case("public@example.com", List.of(), null))) {
      Map<String, Object> profile = new LinkedHashMap<>(Map.of("id", 7, "login", "ada"));
      profile.put("email", c.shown());
      OAuthUser user =
          userOf(
              new GitHubProvider(CONFIG),
              Map.of(
                  "https://api.github.com/user", profile,
                  "https://api.github.com/user/emails", c.emails()));
      assertThat(user.email()).isEqualTo(c.expected());
      assertThat(user.raw()).containsEntry("email", c.shown());
    }
  }

  @Test
  void rejectsAccessDeniedErrorMissingCodeStateMismatchAndMalformedTokenJson() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_KEY", Encrypter.generateKey(),
                        "GOOGLE_CLIENT_ID", "google-cid-1",
                        "GOOGLE_CLIENT_SECRET", "google-sec-1",
                        "GOOGLE_REDIRECT_URI", "https://app.test/auth/google/callback")))
            .withServices(Encrypter.KEY, Encrypter::boot)
            .withServices(SessionManager.KEY, SessionManager::boot)
            .withMiddleware(m -> m.append(StartSession.INSTANCE))
            .withRouting(
                r -> {
                  r.get("/auth/google", req -> OAuth.driver("google").redirect());
                  r.get("/auth/google/callback", req -> {
                    OAuthUser user = OAuth.driver("google").user(req);
                    return Response.text(user.id());
                  });
                  r.get("/auth/google/stateless", req -> {
                    OAuthUser user = OAuth.driver("google").stateless().user(req);
                    return Response.text(user.id());
                  });
                })
            .build()) {
      HttpFake http = HttpFake.on(app);
      TestClient client = TestClient.of(app).withHeader("Host", "app.test").withoutExceptionHandling();

      // 1. Provider callback with ?error=access_denied
      assertThatThrownBy(
              () -> client.get(
                  "/auth/google/callback?error=access_denied&error_description=User+canceled"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("access_denied")
          .hasMessageContaining("User canceled");

      // 2. State mismatch (missing state in session, wrong state, missing state param)
      assertThatThrownBy(() -> client.get("/auth/google/callback?code=abc&state=never-issued"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("state");

      var redir1 = client.get("/auth/google");
      redir1.assertStatus(302);
      assertThatThrownBy(() -> client.get("/auth/google/callback?code=abc&state=tampered"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("state");

      // 3. Missing code parameter (even with valid state or stateless)
      var redir2 = client.get("/auth/google");
      String state2 = parseQuery(redir2.header("Location")).get("state");
      assertThatThrownBy(() -> client.get("/auth/google/callback?state=" + state2))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("missing authorization code");

      assertThatThrownBy(() -> client.get("/auth/google/stateless"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("missing authorization code");

      // 4-6. Token endpoint failure modes in sequence:
      //      (a) malformed JSON, (b) JSON error field, (c) missing access_token
      http.respond(
          "https://oauth2.googleapis.com/token",
          HttpFake.sequence(
              FakeResponse.text("<html>not-json{{{"),
              FakeResponse.json(Map.of("error", "invalid_grant")),
              FakeResponse.json(Map.of("token_type", "Bearer"))));

      assertThatThrownBy(() -> client.get("/auth/google/stateless?code=valid-code"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("malformed JSON");

      assertThatThrownBy(() -> client.get("/auth/google/stateless?code=expired-code"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("invalid_grant");

      assertThatThrownBy(() -> client.get("/auth/google/stateless?code=no-token"))
          .isInstanceOf(OAuthException.class)
          .hasMessageContaining("access_token");
    }
  }

  private static Map<String, String> parseQuery(String url) {
    String raw = URI.create(url).getRawQuery();
    Map<String, String> out = new LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) {
      return out;
    }
    for (String pair : raw.split("&")) {
      int eq = pair.indexOf('=');
      if (eq > 0) {
        out.put(
            URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
            URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
      }
    }
    return out;
  }
}
