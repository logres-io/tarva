package io.belac.larajava.inertia;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import io.belac.larajava.view.ViewRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InertiaErrorPageTest {

  private static Application app(boolean debug, boolean views) {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("APP_KEY", Encrypter.generateKey());
    env.put("APP_ENV", "testing");
    env.put("APP_NAME", "Acme");
    env.put("APP_DEBUG", Boolean.toString(debug));
    env.put("SESSION_DRIVER", "memory");
    env.put("APP_PUBLIC_DIR", "build/no-such-public-dir");
    InertiaMiddleware inertia = InertiaMiddleware.builder()
        .version("v1")
        .errorPage("Error")
        .share(request -> Map.of("status", "shared status", "appName", "Acme"))
        .build();
    var builder = Application.configure(Env.of(env))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot);
    if (views) {
      builder = builder.withServices(ViewRegistry.KEY, ctx -> ViewRegistry.of(new InertiaTestViews()));
    }
    return builder
        .withMiddleware(m -> m.webDefaults().alias("inertia", inertia).appendToGroup("web", "inertia"))
        .withRouting(r -> {
          r.middleware("web").group(web -> {
            web.get("/", request -> Inertia.render("Welcome"));
            web.get("/posts/7/edit", request -> {
              throw new HttpException(403, "Only the author may edit this post.");
            });
            web.get("/down", request -> {
              throw new HttpException(503, "Back soon.").withHeader("Retry-After", "120");
            });
            web.get("/boom", request -> {
              throw new IllegalStateException("the database password is hunter2");
            });
            web.get("/teapot", request -> Response.text("I'm a teapot").withStatus(418));
            web.fallback(request -> {
              throw HttpException.notFound();
            });
          });
          r.get("/api/ping", request -> Response.text("pong"));
        })
        .build();
  }

  @Test
  void anUnknownPageRendersTheErrorComponentThroughTheFallback() {
    try (Application app = app(false, true)) {
      TestClient http = TestClient.of(app);

      // A full visit: the document, with the status and the reason as the title.
      TestResponse full = http.get("/nowhere").assertNotFound();
      full.assertInertia("Error")
          .assertProp("error.status", 404)
          .assertProp("error.message", "Not Found")
          .assertProp("status", "shared status")
          .assertProp("appName", "Acme")
          .assertProp("head.0", "<title data-inertia=\"title\">Not Found \u00b7 Acme</title>");
      assertThat(full.header("Content-Type")).isEqualTo("text/html; charset=utf-8");
      assertThat(full.header("Vary")).isEqualTo("X-Inertia");
      assertThat(full.header("X-Content-Type-Options")).isEqualTo("nosniff");
      assertThat(full.text()).contains("data-component=\"Error\"");

      // A visit by the client: the page as JSON, still a 404.
      TestResponse visit = http.asInertia("v1").get("/nowhere/deeper").assertNotFound();
      assertThat(visit.header("X-Inertia")).isEqualTo("true");
      visit.assertJsonPath("component", "Error").assertJsonPath("url", "/nowhere/deeper");
    }
  }

  @Test
  void aForbiddenPageSaysWhyAndOtherErrorsShowTheirReason() {
    try (Application app = app(false, true)) {
      TestClient visit = TestClient.of(app).asInertia("v1");

      visit.get("/posts/7/edit").assertForbidden().assertInertia("Error")
          .assertProp("error.status", 403)
          .assertProp("error.message", "Only the author may edit this post.");
      // Only a 403 shows the error's own words; the error's headers are kept.
      visit.get("/down").assertStatus(503).assertInertia("Error")
          .assertProp("error.message", "Service Unavailable")
          .assertHeader("Retry-After", "120");
      // A failure never shows what went wrong.
      TestResponse boom = visit.get("/boom").assertStatus(500).assertInertia("Error")
          .assertProp("error.status", 500)
          .assertProp("error.message", "Server Error");
      assertThat(boom.text()).doesNotContain("hunter2");
    }
  }

  @Test
  void responsesThatAreNotFailuresAndRequestsForJsonAreLeftAlone() {
    try (Application app = app(false, true)) {
      TestClient http = TestClient.of(app);

      // A handler's own 4xx response is not an error to render.
      assertThat(http.get("/teapot").assertStatus(418).text()).isEqualTo("I'm a teapot");
      // JSON for a client that asks for it.
      TestResponse json = http.getJson("/nowhere").assertNotFound().assertJsonPath("message", "Not Found");
      assertThat(json.header("X-Inertia")).isNull();
      // Only GET and HEAD reach the fallback: a form posted to a missing page is a plain 404,
      // not a 419 from CSRF protection, and it runs none of the web middleware.
      TestResponse post = http.withoutHeader("Sec-Fetch-Site").post("/nowhere", "").assertNotFound();
      assertThat(post.header("Vary")).isNull();
      assertThat(post.text()).contains("<h1>404</h1>");
      // A route outside the web group is untouched.
      assertThat(http.get("/api/ping").text()).isEqualTo("pong");
      http.get("/api/none").assertNotFound().assertJsonPath("message", "Not Found");
    }
  }

  @Test
  void inDebugModeAServerErrorKeepsItsDetailedPage() {
    try (Application app = app(true, true)) {
      TestClient http = TestClient.of(app);
      TestResponse boom = http.get("/boom").assertStatus(500);
      assertThat(boom.text()).contains("IllegalStateException").doesNotContain("data-page=");
      // Client errors still render the component.
      http.get("/nowhere").assertNotFound().assertInertia("Error");
    }
  }

  @Test
  void whenTheErrorPageItselfFailsThePlainErrorStands() {
    try (Application app = app(false, false)) {
      TestClient http = TestClient.of(app);
      // No views: a full visit can't render the root view, so the standard 404 page is sent.
      TestResponse plain = http.get("/nowhere").assertNotFound();
      assertThat(plain.text()).contains("<h1>404</h1>").doesNotContain("data-page=");
      // The client's visit needs no view.
      http.asInertia("v1").get("/nowhere").assertNotFound().assertInertia("Error");
    }
  }
}
