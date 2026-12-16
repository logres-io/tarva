package dev.tarva.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.http.Response;
import dev.tarva.http.UploadedFile;
import dev.tarva.httpclient.Http;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.mail.Mail;
import dev.tarva.mail.MailFake;
import dev.tarva.oidc.OidcFake;
import dev.tarva.oidc.OidcIdentity;
import dev.tarva.oidc.OidcManager;
import dev.tarva.oidc.OidcProviderConfig;
import dev.tarva.process.ProcessFake;
import dev.tarva.process.Processes;
import dev.tarva.rate.Throttle;
import dev.tarva.session.Session;
import dev.tarva.session.SessionManager;
import dev.tarva.session.StartSession;
import dev.tarva.validation.ValidationErrors;
import dev.tarva.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

  @Test
  void testHarnessFakeOidcAndTeardownForHttpAndProcesses() {
    MutableClock clock = new MutableClock(Instant.parse("2026-06-01T12:00:00Z"));
    OidcProviderConfig provider = OidcProviderConfig.generic(
        "entra", "https://idp.acme.test", "client-1", "secret", "https://app.test/sso/cb");
    OidcManager oidc = new OidcManager(clock).register(provider);
    Application app = Application.configure()
        .withClock(clock)
        .withServices(OidcManager.KEY, ctx -> oidc)
        .withRouting(r -> {
          r.get("/sso/cb", req -> {
            OidcIdentity id = OidcManager.KEY.get().handleCallback("entra", req);
            return Response.json(Map.of("sub", id.subject(), "email", id.email()));
          });
          r.get("/check", req -> Response.json(Map.of(
              "http", Http.get("https://api.example.test/ping").text(),
              "proc", Processes.run("echo", "hi").output())));
        })
        .build();

    try (TestHarness t = TestHarness.of(app, clock)) {
      OidcFake oidcFake = t.fakeOidc();
      oidcFake.respond(
          "entra",
          new OidcIdentity(
              "entra", "https://idp.acme.test", "sub-42", "tid-1",
              "ada@acme.test", "Ada", Set.of(), Set.of(), Map.of(), "tok", null));

      HttpFake httpFake = t.fakeHttp();
      httpFake.respond("https://api.example.test/ping", HttpFake.text("pong"));

      ProcessFake procFake = t.fakeProcesses();
      procFake.respond("echo hi", ProcessFake.result("hello"));

      t.http().get("/sso/cb?code=fake&state=fake")
          .assertOk()
          .assertJsonPath("sub", "sub-42")
          .assertJsonPath("email", "ada@acme.test");

      t.http().get("/check")
          .assertOk()
          .assertJsonPath("http", "pong")
          .assertJsonPath("proc", "hello");

      httpFake.assertSentCount(1);
      procFake.assertRan("echo hi");
    }

    // Also verify ProcessFake.reset(app) and HttpFake.reset(app) allow clean re-installation.
    try (Application resetApp = Application.configure().build()) {
      HttpFake.on(resetApp);
      HttpFake.reset(resetApp);
      HttpFake.on(resetApp).respond("https://example.test/*", HttpFake.text("ok"));
      HttpFake.reset(resetApp);

      ProcessFake.on(resetApp);
      ProcessFake.reset(resetApp);
      ProcessFake.on(resetApp).respond("echo *", ProcessFake.result("ok"));
      ProcessFake.reset(resetApp);
    }
  }

  @Test
  void withoutMiddlewareBypassesByClassAliasAndAllPerTestClient() {
    try (Application app = Application.configure()
        .withMiddleware(m -> {
          m.append(new TestHeaderAuthMiddleware("X-Global-Key", "secret"));
          m.alias("api_key", new TestHeaderAuthMiddleware("X-Route-Key", "route-secret"));
          m.parameterized("throttle", arg -> Throttle.perMinute(Integer.parseInt(arg)));
          m.group("protected", "api_key", "throttle:1");
        })
        .withRouting(r -> {
          r.get("/public", req -> Response.text("ok"));
          r.get("/limited", req -> Response.text("allowed")).middleware("protected");
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Global auth middleware blocks unauthenticated requests by default
      client.get("/public").assertUnauthorized();

      // Bypassing global middleware by class lets /public succeed without header
      client.withoutMiddleware(TestHeaderAuthMiddleware.class)
          .get("/public")
          .assertOk()
          .assertExactText("ok");

      // Original client remains immutable and unaffected
      client.get("/public").assertUnauthorized();

      // With global header set, route middleware ("api_key" + "throttle:1") still enforces limits
      TestClient authed = client.withHeader("X-Global-Key", "secret");
      authed.get("/limited").assertUnauthorized();

      // Bypass "api_key" alias: throttle still runs (1st succeeds, 2nd returns 429)
      TestClient noApiKey = authed.withoutMiddleware("api_key");
      noApiKey.get("/limited").assertOk().assertExactText("allowed");
      noApiKey.get("/limited").assertStatus(429);

      // Bypass "throttle" parameterized base alias (plus "api_key") lets unlimited requests pass
      TestClient noThrottleByAlias = authed.withoutMiddleware("api_key", "throttle");
      noThrottleByAlias.get("/limited").assertOk().assertExactText("allowed");
      noThrottleByAlias.get("/limited").assertOk().assertExactText("allowed");

      // Bypass Throttle by class (and group "protected" by alias) also works
      authed.withoutMiddleware("api_key").withoutMiddleware(Throttle.class)
          .get("/limited")
          .assertOk()
          .assertExactText("allowed");
      authed.withoutMiddleware("protected")
          .get("/limited")
          .assertOk()
          .assertExactText("allowed");

      // withoutMiddleware() bypasses all global + route middleware; withMiddleware() re-enables
      TestClient bypassedAll = client.withoutMiddleware();
      bypassedAll.get("/limited").assertOk().assertExactText("allowed");
      bypassedAll.withMiddleware().get("/public").assertUnauthorized();
    }
  }
}
