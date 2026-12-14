package dev.seroni.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.foundation.Application;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.http.Response;
import dev.seroni.http.UploadedFile;
import dev.seroni.mail.Mail;
import dev.seroni.mail.MailFake;
import dev.seroni.session.Session;
import dev.seroni.session.SessionManager;
import dev.seroni.session.StartSession;
import dev.seroni.validation.ValidationErrors;
import dev.seroni.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestingSuiteTest {

  private static final ServiceKey<String> GREETING_KEY = ServiceKey.create("greeting");

  @Test
  void assertableJsonSupportsNestedWhereTypeMissingAndStrictUnassertedKeys() {
    try (Application app = Application.configure()
        .withRouting(r -> r.get("/profile", req -> {
          Map<String, Object> body = new LinkedHashMap<>();
          body.put("id", 42);
          body.put("name", "Ada");
          body.put("active", true);
          body.put("profile", Map.of("role", "admin", "level", 5));
          body.put("tags", List.of(Map.of("slug", "java", "priority", 1),
              Map.of("slug", "web", "priority", 2)));
          return Response.json(body);
        }))
        .build()) {
      TestClient http = TestClient.of(app);

      // Strict mode: every key interacted with passes.
      http.get("/profile")
          .assertOk()
          .assertSuccessful()
          .assertContentType("application/json")
          .assertJson(json -> json
              .where("id", 42)
              .whereType("name", "string")
              .whereNot("name", "Grace")
              .where("active", node -> node.asBoolean())
              .missing("password")
              .missingAll("secret", "token")
              .has("profile", profile -> profile
                  .where("role", "admin")
                  .where("level", 5))
              .has("tags", 2)
              .has("tags", tags -> tags
                  .count(2)
                  .first(first -> first
                      .where("slug", "java")
                      .etc())));

      // Strict mode fails if an object key is left unasserted without .etc().
      assertThatThrownBy(() -> http.get("/profile")
          .assertJson(json -> json.where("id", 42)))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("unexpected JSON properties");

      // Calling .etc() allows unasserted sibling keys.
      http.get("/profile")
          .assertJson(json -> json.where("id", 42).etc());
    }
  }

  @Test
  void jsonFragmentExactStructureAndValidationErrorAssertions() {
    try (Application app = Application.configure()
        .withRouting(r -> {
          r.get("/payload", req -> Response.json(Map.of(
              "meta", Map.of("version", 2),
              "items", List.of(Map.of("sku", "A1", "qty", 3)))));
          r.post("/submit", req -> {
            throw ValidationException.withMessages(
                Map.of("email", "The email field is required."));
          });
        })
        .build()) {
      TestClient http = TestClient.of(app);

      http.get("/payload")
          .assertExactJson(Map.of(
              "meta", Map.of("version", 2),
              "items", List.of(Map.of("sku", "A1", "qty", 3))))
          .assertJsonFragment(Map.of("sku", "A1", "qty", 3))
          .assertJsonMissing(Map.of("sku", "ZZ"))
          .assertJsonStructure(List.of("meta.version", "items.0.sku"));

      http.postJson("/submit", Map.of())
          .assertClientError()
          .assertJsonValidationErrors("email")
          .assertJsonMissingValidationErrors("name");
    }
  }

  @Test
  void statusHtmlOrderDownloadStreamedAndRedirectFollowingAssertions(@TempDir Path tempDir)
      throws Exception {
    Path csv = tempDir.resolve("report.csv");
    Files.writeString(csv, "id,name\n1,Ada\n", StandardCharsets.UTF_8);

    try (Application app = Application.configure()
        .withRouting(r -> {
          r.get("/page", req -> Response.html(
              "<h1>Welcome</h1><p>First <b>item</b></p><p>Second item</p>"));
          r.get("/report", req -> Response.download(csv, "report.csv"));
          r.get("/stream", req -> Response.stream(
              "text/plain",
              out -> {
                out.write("chunk-1-".getBytes(StandardCharsets.UTF_8));
                out.write("chunk-2".getBytes(StandardCharsets.UTF_8));
              }));
          r.get("/old", req -> Response.redirect("/new?from=old"));
          r.get("/new", req -> Response.text("arrived"));
          r.get("/accepted", req -> Response.status(202));
          r.get("/bad", req -> Response.status(400));
          r.get("/conflict", req -> Response.status(409));
          r.get("/gone", req -> Response.status(410));
          r.get("/boom", req -> {
            throw new IllegalStateException("exploded");
          });
          r.options("/cors", req -> Response.noContent().withHeader("Allow", "GET, OPTIONS"));
        })
        .build()) {
      TestClient http = TestClient.of(app);

      http.get("/page")
          .assertOk()
          .assertSeeInOrder("<h1>Welcome</h1>", "First", "Second")
          .assertSeeText("First item")
          .assertDontSeeText("<b>")
          .assertSeeTextInOrder("Welcome", "First item", "Second item");

      http.get("/report")
          .assertOk()
          .assertDownload()
          .assertDownload("report.csv")
          .assertExactText("id,name\n1,Ada\n");

      http.get("/stream")
          .assertOk()
          .assertStreamed()
          .assertStreamedContent("chunk-1-chunk-2");

      http.get("/old")
          .assertRedirect()
          .assertRedirect("/new?from=old")
          .assertRedirectContains("from=old");

      http.followingRedirects()
          .get("/old")
          .assertOk()
          .assertExactText("arrived");

      http.get("/accepted").assertAccepted().assertSuccessful();
      http.get("/bad").assertBadRequest().assertClientError();
      http.get("/conflict").assertConflict().assertClientError();
      http.get("/gone").assertGone().assertClientError();
      http.post("/accepted", "").assertMethodNotAllowed().assertClientError();
      http.options("/cors").assertNoContent().assertHeader("Allow", "GET, OPTIONS");

      // Default exception handling renders 500; withoutExceptionHandling rethrows directly.
      http.get("/boom").assertServerError();
      assertThatThrownBy(() -> http.withoutExceptionHandling().get("/boom"))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("exploded");
    }
  }

  @Test
  void authHeadersAndMultiBagSessionErrorAssertions() {
    Env env = Env.of(Map.of(
        "APP_KEY", Encrypter.generateKey(),
        "SESSION_DRIVER", "memory"));
    try (Application app = Application.configure(env)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withMiddleware(m -> m.append(new StartSession()))
        .withRouting(r -> {
          r.get("/headers", req -> Response.json(Map.of(
              "auth", String.valueOf(req.header("Authorization")),
              "tenant", String.valueOf(req.header("X-Tenant")),
              "raw", String.valueOf(req.cookie("prefs")))));
          r.post("/login", req -> {
            ValidationErrors errors = new ValidationErrors();
            errors.add("email", "Invalid credentials.");
            Session.current().flashErrors("login", errors);
            return Response.redirect("/login");
          });
          r.post("/clean", req -> Response.redirect("/home"));
        })
        .build()) {
      TestClient http = TestClient.of(app);

      http.withToken("tok-123")
          .withHeaders(Map.of("X-Tenant", "acme"))
          .withUnencryptedCookie("prefs", "dark")
          .get("/headers")
          .assertOk()
          .assertJsonPath("auth", "Bearer tok-123")
          .assertJsonPath("tenant", "acme")
          .assertJsonPath("raw", "dark");

      http.withBasicAuth("ada", "secret")
          .get("/headers")
          .assertOk()
          .assertJsonPath("auth", "Basic YWRhOnNlY3JldA==");

      http.post("/login", "")
          .assertRedirect("/login")
          .assertSessionHasErrorsIn("login", "email");

      http.newBrowser()
          .post("/clean", "")
          .assertRedirect("/home")
          .assertSessionHasNoErrors();
    }
  }

  @Test
  void mutableClockTimeTravelAndScopedTravelBack() {
    Instant base = Instant.parse("2026-06-15T10:30:45.789Z");
    MutableClock clock = new MutableClock(base);

    clock.travel(Duration.ofMinutes(5));
    assertThat(clock.instant()).isEqualTo(base.plus(Duration.ofMinutes(5)));

    clock.travelBack();
    assertThat(clock.instant()).isEqualTo(base);

    clock.travel(Duration.ofHours(2), () ->
        assertThat(clock.instant()).isEqualTo(base.plus(Duration.ofHours(2))));
    assertThat(clock.instant()).isEqualTo(base);

    clock.freezeSecond();
    assertThat(clock.instant()).isEqualTo(Instant.parse("2026-06-15T10:30:45Z"));

    Instant target = Instant.parse("2027-01-01T00:00:00Z");
    clock.travelTo(target);
    assertThat(clock.instant()).isEqualTo(target);

    clock.travelBack();
    assertThat(clock.instant()).isEqualTo(base);
  }

  @Test
  void testHarnessCoordinatesTimeTravelSwapsAndFrameworkFakes() {
    MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    Application app = Application.configure()
        .withClock(clock)
        .withServices(GREETING_KEY, ctx -> "real-hello")
        .withRouting(r -> r.get("/greet", req -> {
          Mail.to("ada@example.com").send(Mail.message().subject("Hi").text("Welcome"));
          return Response.json(Map.of(
              "greeting", GREETING_KEY.get(),
              "now", clock.instant().toString()));
        }))
        .build();

    try (TestHarness t = TestHarness.of(app, clock)) {
      t.swap(GREETING_KEY, "test-hello");
      MailFake mail = t.fakeMail();
      t.travel(Duration.ofDays(3));

      t.http().get("/greet")
          .assertOk()
          .assertJsonPath("greeting", "test-hello")
          .assertJsonPath("now", "2026-01-04T00:00:00Z");

      assertThat(mail.sent()).hasSize(1);
      mail.assertSentTo("ada@example.com", email -> "Hi".equals(email.subject()));

      t.travelBack();
      assertThat(t.clock().instant()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }
  }

  @Test
  void fakeUploadedFilesPassMagicByteDetection() {
    UploadedFile avatar = UploadedFile.fakeImage("avatar", "photo.png");
    assertThat(avatar.isImage()).isTrue();
    assertThat(avatar.detectedMimeType()).isEqualTo("image/png");

    UploadedFile doc = UploadedFile.fake("doc", "invoice.pdf", 2);
    assertThat(doc.size()).isEqualTo(2048);
    assertThat(doc.detectedMimeType()).isEqualTo("application/pdf");
  }
}
