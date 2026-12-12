package io.belac.larajava.inertia;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.head.Head;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Response;
import io.belac.larajava.routing.RouteGroup;
import io.belac.larajava.routing.Router;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import io.belac.larajava.validation.ValidationErrors;
import io.belac.larajava.validation.ValidationException;
import io.belac.larajava.view.ViewRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class InertiaTest {

  private static final PageUser TAYLOR = new PageUser(1, "Taylor", "taylor@example.com");

  private static Application app(InertiaMiddleware inertia, Consumer<Router> routes) {
    return app(Map.of(), MutableClock.startingAtEpochOf2026(), inertia, routes);
  }

  private static Application app(
      Map<String, String> extraEnv,
      MutableClock clock,
      InertiaMiddleware inertia,
      Consumer<Router> routes) {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("APP_KEY", Encrypter.generateKey());
    env.put("APP_ENV", "testing");
    env.put("APP_NAME", "Acme");
    env.put("APP_URL", "http://localhost");
    env.put("SESSION_DRIVER", "memory");
    env.put("APP_PUBLIC_DIR", "build/no-such-public-dir");
    env.putAll(extraEnv);
    return Application.configure(Env.of(env))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(ViewRegistry.KEY, ctx -> ViewRegistry.of(new InertiaTestViews()))
        .withMiddleware(m -> m.webDefaults().alias("inertia", inertia).appendToGroup("web", "inertia"))
        .withRouting(r -> {
          RouteGroup web = r.middleware("web");
          web.group(routes);
        })
        .build();
  }

  private static InertiaMiddlewareBuilder v1() {
    return InertiaMiddleware.builder().version("v1");
  }

  @Test
  void aFullVisitRendersTheRootViewWithThePageInAScriptElement() {
    try (Application app = app(v1().build(), web -> web.get("/users/{user}", request -> {
      Head.setTitle("Taylor");
      Inertia.viewData("theme", "dark");
      return Inertia.render("Users/Show",
          "user", TAYLOR,
          "bio", "<script>alert('x & y')</script>\u2028",
          "nothing", null);
    }))) {
      TestResponse page = TestClient.of(app).get("/users/1?tab=posts").assertOk();

      assertThat(page.header("Content-Type")).isEqualTo("text/html; charset=utf-8");
      assertThat(page.header("Vary")).isEqualTo("X-Inertia");
      assertThat(page.header("X-Inertia")).isNull();
      page.assertViewIs("app");
      // The page is JSON in a script element, escaped so that nothing in a prop ends it.
      assertThat(page.text())
          .startsWith("<!DOCTYPE html><html data-view=\"app\" data-theme=\"dark\" data-ssr=\"false\""
              + " data-component=\"Users/Show\"><head>\n"
              + "<title data-inertia=\"title\">Taylor \u00b7 Acme</title>\n</head><body>"
              + "<script data-page=\"app\" type=\"application/json\">{\"component\":\"Users/Show\","
              + "\"props\":{\"bio\":\"\\u003cscript\\u003ealert('x \\u0026 y')\\u003c/script\\u003e"
              + "\\u2028\",\"errors\":{},")
          .endsWith(",\"url\":\"/users/1?tab=posts\",\"version\":\"v1\",\"sharedProps\":"
              + "[\"errors\",\"head\"]}</script><div id=\"app\"></div></body></html>");
      page.assertInertia("Users/Show")
          .assertProp("user.name", "Taylor")
          .assertProp("user.id", 1)
          .assertProp("bio", "<script>alert('x & y')</script>\u2028")
          .assertProp("nothing", null)
          .assertProp("errors", Map.of())
          .assertProp("head.0", "<title data-inertia=\"title\">Taylor \u00b7 Acme</title>")
          .assertPropMissing("user.password");
      assertThat(page.prop("user", PageUser.class)).isEqualTo(TAYLOR);
    }
  }

  @Test
  void aVisitByTheClientGetsThePageAsJson() {
    try (Application app = app(v1().rootId("root").rootView("shell").build(), web -> {
      web.get("/users", request -> Inertia.render("Users/Index", Map.of("users", List.of(TAYLOR))));
      web.inertia("/about", "About");
      web.inertia("/terms", "Legal", Map.of("kind", "terms"));
    })) {
      TestClient http = TestClient.of(app);
      TestResponse page = http.asInertia("v1").get("/users?page=2").assertOk();

      assertThat(page.header("Content-Type")).isEqualTo("application/json");
      assertThat(page.header("X-Inertia")).isEqualTo("true");
      assertThat(page.header("Vary")).isEqualTo("X-Inertia");
      page.assertJsonPath("component", "Users/Index")
          .assertJsonPath("url", "/users?page=2")
          .assertJsonPath("version", "v1")
          .assertJsonPath("props.users.0.email", "taylor@example.com")
          .assertJsonMissingPath("deferredProps")
          .assertJsonMissingPath("flash")
          .assertJsonMissingPath("encryptHistory");
      page.assertInertia("Users/Index").assertPropCount("users", 1);

      http.asInertia("v1").get("/about").assertInertia("About");
      http.asInertia("v1").get("/terms").assertInertia("Legal").assertProp("kind", "terms");
      // The root view and the mount element's id are the application's choice.
      assertThat(http.get("/about").assertViewIs("shell").text())
          .contains("<html data-view=\"shell\"")
          .contains("<script data-page=\"root\" type=\"application/json\">")
          .endsWith("</script><div id=\"root\"></div></body></html>");
    }
  }

  @Test
  void sharedPropsComeFirstAndDottedKeysJoinThem() {
    AtomicInteger userLoads = new AtomicInteger();
    InertiaMiddleware inertia = v1()
        .share(request -> Map.of(
            "app", Map.of("name", "Acme", "locale", "en"),
            "auth", Inertia.lazy(() -> {
              userLoads.incrementAndGet();
              return Map.of("user", TAYLOR);
            })))
        .build();
    try (Application app = app(inertia, web -> {
      web.get("/dashboard", request -> {
        Inertia.share("tenant", "north");
        return Inertia.render("Dashboard",
            "auth.can", Map.of("publish", true),
            "app.locale", "fr",
            "stats", Map.of("visits", 3));
      });
      web.get("/plain", request -> Inertia.render("Plain", Map.of("tenant", "page wins")));
    })) {
      TestClient http = TestClient.of(app).asInertia("v1");

      TestResponse page = http.get("/dashboard").assertInertia("Dashboard")
          .assertProp("app.name", "Acme")
          .assertProp("app.locale", "fr")
          .assertProp("auth.user.name", "Taylor")
          .assertProp("auth.can.publish", true)
          .assertProp("tenant", "north")
          .assertProp("stats.visits", 3);
      page.assertJsonPath("sharedProps", List.of("app", "auth", "errors", "head", "tenant"));
      assertThat(userLoads).hasValue(1);

      // A prop shared by a handler belongs to its request, and a page's own prop replaces a
      // shared one of the same name.
      http.get("/plain").assertPropMissing("stats").assertProp("tenant", "page wins")
          .assertJsonPath("sharedProps", List.of("app", "auth", "errors", "head"));
    }
  }

  @Test
  void partialReloadsSendOnlyWhatTheyAskForAndRunOnlyThoseSuppliers() {
    AtomicInteger reviews = new AtomicInteger();
    AtomicInteger teams = new AtomicInteger();
    AtomicInteger stats = new AtomicInteger();
    try (Application app = app(v1().build(), web -> web.get("/posts/7", request ->
        Inertia.render("Posts/Show",
            "post", Map.of("id", 7, "title", "Hello"),
            "reviews", Inertia.optional(() -> {
              reviews.incrementAndGet();
              return List.of(Map.of("rating", 5));
            }),
            "teams", Inertia.lazy(() -> {
              teams.incrementAndGet();
              return List.of("core");
            }),
            "stats", Inertia.defer(() -> {
              stats.incrementAndGet();
              return Map.of("visits", 120);
            }),
            "sidebar", Inertia.defer(() -> List.of("a", "b"), "sidebar"),
            "now", Inertia.always("12:00"))))) {
      TestClient http = TestClient.of(app);

      // The first visit: optional and deferred props are left out and their suppliers not run.
      TestResponse page = http.get("/posts/7").assertInertia("Posts/Show")
          .assertProp("post.title", "Hello")
          .assertProp("teams.0", "core")
          .assertProp("now", "12:00")
          .assertPropMissing("reviews")
          .assertPropMissing("stats")
          .assertPropMissing("sidebar")
          .assertDeferred("stats", "sidebar")
          .assertDeferredIn("sidebar", "sidebar")
          .assertDeferredIn("default", "stats");
      assertThat(reviews).hasValue(0);
      assertThat(stats).hasValue(0);
      assertThat(teams).hasValue(1);

      // Only: the named prop, and the always prop; the head stays as the client has it.
      TestResponse only = page.reloadOnly("reviews")
          .assertProp("reviews.0.rating", 5)
          .assertProp("now", "12:00")
          .assertProp("errors", Map.of())
          .assertPropMissing("post")
          .assertPropMissing("teams")
          .assertPropMissing("head")
          .assertJsonMissingPath("deferredProps");
      assertThat(only.header("X-Inertia")).isEqualTo("true");
      assertThat(reviews).hasValue(1);
      assertThat(teams).hasValue(1);

      // A path inside a prop asks for that part alone.
      page.reloadOnly("post.title").assertProp("post", Map.of("title", "Hello"));

      // Except: everything but the named props; a deferred prop not excepted now loads.
      page.reloadExcept("reviews", "teams", "sidebar")
          .assertProp("post.id", 7)
          .assertProp("stats.visits", 120)
          .assertPropMissing("reviews")
          .assertPropMissing("teams")
          .assertPropMissing("sidebar");
      assertThat(teams).hasValue(1);

      // The browser's follow-up requests for the deferred props.
      page.loadDeferredProps().assertProp("stats.visits", 120).assertProp("sidebar", List.of("a", "b"));
      page.loadDeferredGroups("sidebar").assertProp("sidebar.1", "b").assertPropMissing("stats");

      // Partial headers for another component are a full visit of this one.
      http.asInertia("v1")
          .withHeader("X-Inertia-Partial-Component", "Posts/Index")
          .withHeader("X-Inertia-Partial-Data", "reviews")
          .get("/posts/7")
          .assertProp("post.id", 7)
          .assertPropMissing("reviews")
          .assertDeferred("stats");

      // A plain reload is a full visit by the client.
      page.reload().assertProp("post.id", 7).assertPropMissing("reviews").assertDeferred("stats");
    }
  }

  @Test
  void aSupplierMayReturnAPropAndAReloadTakesASuppliersMapWhole() {
    try (Application app = app(v1().build(), web -> web.get("/feed", request ->
        Inertia.render("Feed",
            "items", Inertia.lazy(() -> Inertia.merge(List.of(1, 2)).matchOn("id")),
            "filters", Inertia.lazy(() -> Map.of("tag", "java", "sort", "new")),
            "ids", Map.of(1, "one"))))) {
      TestClient http = TestClient.of(app);
      TestResponse page = http.get("/feed")
          .assertProp("items", List.of(1, 2))
          .assertProp("ids", Map.of("1", "one"));
      page.assertInertia("Feed");
      assertThat(page.inertiaPage().path("mergeProps").toString()).isEqualTo("[\"items\"]");
      assertThat(page.inertiaPage().path("matchPropsOn").toString()).isEqualTo("[\"items.id\"]");

      page.reloadOnly("filters").assertProp("filters", Map.of("tag", "java", "sort", "new"));
    }
  }

  @Test
  void mergePropsTellTheClientHowToCombineThemUnlessTheVisitResetsThem() {
    try (Application app = app(v1().build(), web -> web.get("/feed", request ->
        Inertia.render("Feed",
            "posts", Inertia.merge(List.of(Map.of("id", 1))).matchOn("id"),
            "alerts", Inertia.merge(List.of("new")).prepend(),
            "settings", Inertia.deepMerge(Map.of("a", Map.of("b", 1))),
            "page", Inertia.lazy(() -> Map.of("data", List.of(1), "older", List.of(0)))
                .appendAt("data").prependAt("older"),
            "more", Inertia.defer(() -> List.of(3)).merge())))) {
      TestClient http = TestClient.of(app).asInertia("v1");

      http.get("/feed")
          .assertJsonPath("mergeProps", List.of("more", "page.data", "posts"))
          .assertJsonPath("prependProps", List.of("alerts", "page.older"))
          .assertJsonPath("deepMergeProps", List.of("settings"))
          .assertJsonPath("matchPropsOn", List.of("posts.id"))
          .assertJsonPath("deferredProps", Map.of("default", List.of("more")));

      http.withHeader("X-Inertia-Reset", "posts, settings").get("/feed")
          .assertJsonPath("mergeProps", List.of("more", "page.data"))
          .assertJsonMissingPath("deepMergeProps")
          .assertJsonMissingPath("matchPropsOn");

      // A partial reload describes only the props it asks for.
      http.withHeader("X-Inertia-Partial-Component", "Feed")
          .withHeader("X-Inertia-Partial-Data", "more")
          .get("/feed")
          .assertJsonPath("props.more", List.of(3))
          .assertJsonPath("mergeProps", List.of("more"))
          .assertJsonMissingPath("prependProps")
          .assertJsonMissingPath("deepMergeProps");
    }
  }

  @Test
  void oncePropsAreKeptByTheClientAndNotWorkedOutAgain() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    long now = clock.instant().toEpochMilli();
    AtomicInteger plans = new AtomicInteger();
    Instant midnight = Instant.parse("2026-06-01T00:00:00Z");
    try (Application app = app(Map.of(), clock, v1().build(), web -> {
      web.get("/billing", request -> Inertia.render("Billing",
          "plans", Inertia.once(() -> {
            plans.incrementAndGet();
            return List.of("free", "pro");
          }),
          "rates", Inertia.once(Map.of("usd", 1)).as("fx").expiresAfter(Duration.ofHours(1)),
          "notice", Inertia.once("sale").until(midnight),
          "countries", Inertia.defer(() -> List.of("ZA")).once()));
      web.get("/fresh", request -> Inertia.render("Billing",
          "plans", Inertia.once(() -> List.of("free")).fresh()));
    })) {
      TestClient http = TestClient.of(app);

      Map<String, Object> never = new LinkedHashMap<>();
      never.put("prop", "plans");
      never.put("expiresAt", null);
      Map<String, Object> countries = new LinkedHashMap<>(never);
      countries.put("prop", "countries");
      TestResponse first = http.get("/billing")
          .assertProp("plans", List.of("free", "pro"))
          .assertProp("rates.usd", 1)
          .assertDeferred("countries");
      assertThat(first.inertiaPage().path("onceProps").toString()).isEqualTo(
          "{\"countries\":{\"prop\":\"countries\",\"expiresAt\":null},"
              + "\"fx\":{\"prop\":\"rates\",\"expiresAt\":" + (now + 3_600_000) + "},"
              + "\"notice\":{\"prop\":\"notice\",\"expiresAt\":" + midnight.toEpochMilli() + "},"
              + "\"plans\":{\"prop\":\"plans\",\"expiresAt\":null}}");
      assertThat(plans).hasValue(1);

      // The client says which it holds: they are left out, their suppliers don't run, and a
      // deferred one it holds is not asked for again.
      TestResponse second = http.asInertia("v1")
          .withHeader("X-Inertia-Except-Once-Props", "plans,fx,countries")
          .get("/billing")
          .assertPropMissing("plans")
          .assertPropMissing("rates")
          .assertProp("notice", "sale")
          .assertJsonMissingPath("deferredProps");
      assertThat(second.inertiaPage().path("onceProps").propertyNames())
          .containsExactly("countries", "fx", "notice", "plans");
      assertThat(plans).hasValue(1);

      // A full page visit sends them whatever the header says, and fresh() always sends.
      http.withHeader("X-Inertia-Except-Once-Props", "plans").get("/billing")
          .assertProp("plans", List.of("free", "pro"));
      http.asInertia("v1").withHeader("X-Inertia-Except-Once-Props", "plans").get("/fresh")
          .assertProp("plans", List.of("free"));
    }
  }

  @Test
  void aRescuedPropThatFailsIsLeftOutAndAnyOtherFailureFailsThePage() {
    try (Application app = app(v1().build(), web -> {
      web.get("/rescued", request -> Inertia.render("Report",
          "title", "Q3",
          "chart", Inertia.lazy(() -> {
            throw new IllegalStateException("the chart service is down");
          }).rescue(),
          "totals", Inertia.defer(() -> {
            throw new java.io.IOException("disk");
          }).rescue()));
      web.get("/broken", request -> Inertia.render("Report",
          "chart", Inertia.lazy(() -> {
            throw new java.io.IOException("disk");
          })));
      web.get("/gone", request -> Inertia.render("Report",
          "chart", Inertia.lazy(() -> {
            throw HttpException.notFound();
          })));
    })) {
      TestClient http = TestClient.of(app);
      TestResponse page = http.get("/rescued").assertOk()
          .assertProp("title", "Q3")
          .assertPropMissing("chart")
          .assertDeferred("totals");
      assertThat(page.inertiaPage().path("rescuedProps").toString()).isEqualTo("[\"chart\"]");
      assertThat(page.loadDeferredProps().assertPropMissing("totals").inertiaPage()
          .path("rescuedProps").toString()).isEqualTo("[\"totals\"]");

      http.get("/broken").assertStatus(500);
      // A supplier's HTTP error is the page's.
      http.get("/gone").assertNotFound();
    }
  }

  @Test
  void anotherAssetVersionSendsTheClientToLoadThePageInFull() {
    AtomicInteger handled = new AtomicInteger();
    InertiaMiddleware inertia = InertiaMiddleware.builder()
        .version(request -> request.query("v") == null ? "v2" : "v" + request.query("v"))
        .build();
    try (Application app = app(inertia, web -> {
      web.get("/users", request -> {
        handled.incrementAndGet();
        return Inertia.render("Users/Index");
      });
      web.post("/users", request -> {
        handled.incrementAndGet();
        return Redirect.to("/users").with("status", "Saved.");
      });
      web.get("/status", request -> Response.text(String.valueOf(request.session().string("status"))));
    })) {
      TestClient http = TestClient.of(app);

      TestResponse stale = http.asInertia("v1").get("/users?page=2").assertStatus(409);
      assertThat(stale.header("X-Inertia-Location")).isEqualTo("http://localhost/users?page=2");
      assertThat(stale.header("X-Inertia-Version")).isEqualTo("v2");
      assertThat(stale.text()).isEmpty();
      assertThat(handled).hasValue(0);

      http.asInertia("v2").get("/users").assertOk().assertJsonPath("version", "v2");
      http.asInertia("v9").get("/users?v=9").assertOk().assertJsonPath("version", "v9");
      // A full visit sends no version, and a form post is never turned away for its version.
      http.get("/users").assertOk().assertInertia("Users/Index");
      http.asInertia("v1").post("/users", "").assertRedirect("/users");
      assertThat(handled).hasValue(4);

      // The 409 keeps the session's flash data for the full visit that follows it.
      http.asInertia("v1").get("/users").assertStatus(409);
      assertThat(http.get("/status").text()).isEqualTo("Saved.");
    }
  }

  @Test
  void redirectsAfterAClientVisitFollowWithGetAndKeepTheirFragment() {
    try (Application app = app(v1().build(), web -> {
      web.put("/users/1", request -> Redirect.to("/users/1"));
      web.patch("/users/1", request -> Redirect.to("/users/1"));
      web.delete("/users/1", request -> Redirect.to("/users"));
      web.post("/users", request -> Redirect.to("/users/2"));
      web.post("/moved", request -> Response.redirect("/users", 301));
      web.post("/docs", request -> {
        Inertia.preserveFragment();
        return Redirect.to("/docs/install#windows").withCookie("seen", "1");
      });
      web.get("/docs/install", request -> Inertia.render("Docs"));
      web.get("/pay", request -> Inertia.location("https://pay.example.com/checkout?o=7"));
    })) {
      TestClient http = TestClient.of(app);
      TestClient visit = http.asInertia("v1");

      visit.put("/users/1", "").assertStatus(303).assertHeader("Location", "/users/1");
      visit.patch("/users/1", "").assertStatus(303);
      visit.delete("/users/1").assertStatus(303).assertHeader("Location", "/users");
      visit.post("/users", "").assertStatus(302);
      visit.post("/moved", "").assertStatus(301);
      // Without the client, a redirect is what the handler made it.
      http.put("/users/1", "").assertStatus(302).assertHeader("Vary", "X-Inertia");

      // The browser never sends a fragment to the server, so the client must visit the URL.
      TestResponse fragment = visit.post("/docs", "").assertStatus(409)
          .assertHeader("X-Inertia-Redirect", "/docs/install#windows")
          .assertHeaderMissing("Location")
          .assertCookiePresent("seen");
      assertThat(fragment.text()).isEmpty();
      visit.withHeader("Purpose", "prefetch").post("/docs", "").assertStatus(302);
      http.post("/docs", "").assertStatus(302).assertHeader("Location", "/docs/install#windows");
      visit.get("/docs/install").assertJsonPath("preserveFragment", true);
      visit.get("/docs/install").assertJsonMissingPath("preserveFragment");

      // An address outside the application.
      visit.get("/pay").assertStatus(409)
          .assertHeader("X-Inertia-Location", "https://pay.example.com/checkout?o=7");
      http.get("/pay").assertRedirect("https://pay.example.com/checkout?o=7");
    }
  }

  @Test
  void flashDataReachesTheNextRenderedPageOnceEvenAcrossRedirects() {
    try (Application app = app(v1().build(), web -> {
      web.post("/posts", request -> {
        Inertia.flash("toast", Map.of("kind", "success", "text", "Post <b>saved</b>."));
        Inertia.flash("count", 9007199254740993L);
        return Redirect.to("/hop");
      });
      web.get("/hop", request -> Redirect.to("/posts"));
      web.get("/posts", request -> Inertia.render("Posts/Index"));
      web.get("/now", request -> {
        Inertia.flash("toast", "Here.");
        return Inertia.render("Posts/Index");
      });
    })) {
      TestClient http = TestClient.of(app);
      TestClient visit = http.asInertia("v1");

      visit.post("/posts", "").assertRedirect("/hop");
      visit.get("/hop").assertRedirect("/posts");
      TestResponse page = visit.get("/posts").assertInertia("Posts/Index")
          .assertFlash("toast.kind", "success")
          .assertFlash("toast.text", "Post <b>saved</b>.")
          .assertFlash("count", 9007199254740993L)
          .assertPropMissing("toast");
      // The number arrives digit for digit, and markup is escaped for the root view.
      assertThat(page.text()).contains("\"count\":9007199254740993")
          .contains("Post \\u003cb\\u003esaved\\u003c/b\\u003e.");
      visit.get("/posts").assertJsonMissingPath("flash");

      // Flashed and rendered by the same request.
      http.get("/now").assertFlash("toast", "Here.");
      http.get("/posts").assertInertia("Posts/Index");
      assertThat(http.get("/posts").inertiaPage().has("flash")).isFalse();
    }
  }

  @Test
  void historyIsEncryptedAndClearedWhenAsked() {
    try (Application app = app(v1().encryptHistory(true).build(), web -> {
      web.get("/account", request -> Inertia.render("Account"));
      web.get("/public", request -> {
        Inertia.encryptHistory(false);
        return Inertia.render("Public");
      });
      web.post("/logout", request -> {
        Inertia.clearHistory();
        return Redirect.to("/public");
      });
    })) {
      TestClient visit = TestClient.of(app).asInertia("v1");
      visit.get("/account").assertJsonPath("encryptHistory", true).assertJsonMissingPath("clearHistory");
      visit.get("/public").assertJsonMissingPath("encryptHistory");
      visit.post("/logout", "").assertRedirect("/public");
      visit.get("/public").assertJsonPath("clearHistory", true);
      visit.get("/public").assertJsonMissingPath("clearHistory");
    }
    try (Application app = app(v1().build(), web -> web.get("/vault", request -> {
      Inertia.encryptHistory();
      return Inertia.render("Vault");
    }))) {
      TestClient.of(app).asInertia("v1").get("/vault").assertJsonPath("encryptHistory", true);
    }
  }

  @Test
  void validationErrorsComeBackAsTheErrorsPropAfterTheRedirect() {
    Consumer<Router> routes = web -> {
      web.get("/users/create", request -> Inertia.render("Users/Create"));
      web.post("/users", request -> {
        ValidationErrors errors = new ValidationErrors();
        errors.add("email", "The email field is required.");
        errors.add("email", "The email must be a valid email address.");
        errors.add("name", "The name field is required.");
        throw new ValidationException(errors);
      });
    };
    try (Application app = app(v1().build(), routes)) {
      TestClient visit = TestClient.of(app).asInertia("v1").from("/users/create");

      // The client's XHR asks for HTML, so the failure is a redirect back, not a 422 as JSON.
      visit.post("/users", "").assertRedirect("/users/create").assertSessionHasErrors("email", "name");
      visit.get("/users/create").assertInertia("Users/Create")
          .assertProp("errors.email", "The email field is required.")
          .assertProp("errors.name", "The name field is required.");
      visit.get("/users/create").assertProp("errors", Map.of());

      // A form that names an error bag gets its errors under that name.
      visit.post("/users", "");
      visit.withHeader("X-Inertia-Error-Bag", "createUser").get("/users/create")
          .assertProp("errors.createUser.email", "The email field is required.")
          .assertPropMissing("errors.email");

      // A partial reload for other props still carries the errors.
      visit.post("/users", "");
      visit.withHeader("X-Inertia-Partial-Component", "Users/Create")
          .withHeader("X-Inertia-Partial-Data", "roles")
          .get("/users/create")
          .assertProp("errors.name", "The name field is required.");
    }
    try (Application app = app(v1().allErrors(true).build(), routes)) {
      TestClient visit = TestClient.of(app).asInertia("v1").from("/users/create");
      visit.post("/users", "");
      visit.get("/users/create").assertProp("errors.email",
          List.of("The email field is required.", "The email must be a valid email address."));
    }
  }

  @Test
  void theHeadPropIsReservedForThePagesHead() {
    try (Application app = app(v1().build(), web -> {
      web.get("/page", request -> Inertia.render("Page", "head", "mine"));
      web.get("/nested", request -> Inertia.render("Page", "head.title", "mine"));
      web.get("/shared", request -> {
        Inertia.share("head", "mine");
        return Inertia.render("Page");
      });
      web.get("/header", request -> Inertia.render("Page", "header", "fine"));
    })) {
      TestClient http = TestClient.of(app);
      http.get("/page").assertStatus(500);
      http.get("/nested").assertStatus(500);
      http.get("/shared").assertStatus(500);
      http.get("/header").assertOk().assertProp("header", "fine");
    }
    try (Application app = app(v1().share(request -> Map.of("head", "mine")).build(),
        web -> web.get("/page", request -> Inertia.render("Page")))) {
      TestClient.of(app).get("/page").assertStatus(500);
    }
  }

  @Test
  void aPageOnARouteWithoutTheMiddlewareFailsAndSaysWhy() {
    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing", "APP_DEBUG", "true")))
        .withRouting(r -> r.get("/bare", request -> Inertia.render("Bare")))
        .build()) {
      TestClient.of(app).getJson("/bare").assertStatus(500)
          .assertJsonPath("message", "Inertia.render: GET /bare has no Inertia: add InertiaMiddleware"
              + " to the route's middleware");
    }
  }

  @Test
  void aFullVisitWithoutViewsFailsAndSaysWhy() {
    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing", "APP_DEBUG", "true")))
        .withMiddleware(m -> m.alias("inertia", InertiaMiddleware.builder().version("v1").build()))
        .withRouting(r -> r.get("/page", request -> Inertia.render("Page")).middleware("inertia"))
        .build()) {
      TestClient http = TestClient.of(app);
      // No session and no views are needed to answer the client.
      http.asInertia("v1").get("/page").assertOk().assertInertia("Page").assertProp("errors", Map.of());
      assertThat(http.getJson("/page").assertStatus(500).json().path("message").asString())
          .contains("the application has no views: bind ViewRegistry.KEY");
    }
  }
}
