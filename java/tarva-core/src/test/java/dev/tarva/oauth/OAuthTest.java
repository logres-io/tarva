package dev.tarva.oauth;

import static org.assertj.core.api.Assertions.assertThat;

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

final class OAuthTest {

  @Test
  void githubFullRedirectPkceStateAndCallbackFlow() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                        "GITHUB_CLIENT_ID", "gh-client-1",
                        "GITHUB_CLIENT_SECRET", "gh-secret-1",
                        "GITHUB_REDIRECT_URI", "https://app.test/auth/github/callback")))
            .withServices(Encrypter.KEY, Encrypter::boot)
            .withServices(SessionManager.KEY, SessionManager::boot)
            .withMiddleware(m -> m.append(StartSession.INSTANCE))
            .withRouting(
                r -> {
                  r.get("/auth/github", req -> OAuth.driver("github").redirect());
                  r.get(
                      "/auth/github/callback",
                      req -> {
                        OAuthUser user = OAuth.driver("github").user(req);
                        return Response.json(
                            Map.of(
                                "provider", user.provider(),
                                "id", user.id(),
                                "nickname", user.nickname(),
                                "email", user.email(),
                                "token", user.token()));
                      });
                })
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://github.com/login/oauth/access_token",
          FakeResponse.json(Map.of("access_token", "gho_token_123")));
      http.respond(
          "https://api.github.com/user",
          FakeResponse.json(
              Map.of("id", 77, "login", "octocat", "name", "The Octocat", "avatar_url", "https://img")));
      http.respond(
          "https://api.github.com/user/emails",
          FakeResponse.json(
              List.of(Map.of("email", "octocat@github.com", "primary", true, "verified", true))));

      TestClient client = TestClient.of(app).withHeader("Host", "app.test");
      var redirect = client.get("/auth/github");
      redirect.assertStatus(302);
      String location = redirect.header("Location");
      assertThat(location).startsWith("https://github.com/login/oauth/authorize?");
      Map<String, String> query = parseQuery(location);
      assertThat(query).containsEntry("client_id", "gh-client-1");
      assertThat(query).containsEntry("code_challenge_method", "S256");
      assertThat(query.get("state")).isNotBlank();

      // Tampered state is rejected WITHOUT consuming the live attempt from redirect 1
      var badState = client.get("/auth/github/callback?code=abc&state=wrong-state");
      badState.assertStatus(500);

      // Starting a second concurrent attempt preserves attempt 1 too
      var redirect2 = client.get("/auth/github");
      String state1 = query.get("state");
      String state2 = parseQuery(redirect2.header("Location")).get("state");
      assertThat(state2).isNotEqualTo(state1);

      // Original attempt 1 still succeeds after the tampered callback and second attempt!
      var ok = client.get("/auth/github/callback?code=valid-code&state=" + state1);
      ok.assertOk();
      assertThat(ok.text())
          .contains("\"provider\":\"github\"")
          .contains("\"id\":\"77\"")
          .contains("\"nickname\":\"octocat\"")
          .contains("\"email\":\"octocat@github.com\"")
          .contains("\"token\":\"gho_token_123\"");

      // Secondary host redirects to canonical callback host before generating state
      var secondary = client.withHeader("Host", "secondary.test").get("/auth/github?next=%2Fhome");
      secondary.assertStatus(302);
      assertThat(secondary.header("Location")).isEqualTo("https://app.test/auth/github?next=%2Fhome");
      assertThat(secondary.header("Cache-Control")).isEqualTo("no-store");
    }
  }

  @Test
  void oauthFakeReturnsScriptedUserWithoutNetworkOrCredentials() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withRouting(
                r ->
                    r.get(
                        "/cb",
                        req -> Response.text(OAuth.driver("google").stateless().user(req).email())))
            .build()) {
      try (OAuthFake fake = OAuthFake.on(app)) {
        fake.user(
            "google",
            new OAuthUser(
                "google",
                "sub-1",
                null,
                "Ada Lovelace",
                "ada@example.com",
                null,
                "tok",
                null,
                3600L,
                Map.of()));
        var res = TestClient.of(app).get("/cb");
        res.assertOk();
        assertThat(res.text()).isEqualTo("ada@example.com");
      }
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
