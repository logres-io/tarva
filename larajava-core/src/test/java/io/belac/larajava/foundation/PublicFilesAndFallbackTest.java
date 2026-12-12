package io.belac.larajava.foundation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublicFilesAndFallbackTest {

  private static Path publicDir(Path dir) throws Exception {
    Path pub = dir.resolve("public");
    Files.createDirectories(pub.resolve("build/assets"));
    Files.createDirectories(pub.resolve("build/.vite"));
    Files.createDirectories(pub.resolve("docs"));
    Files.writeString(pub.resolve("robots.txt"), "User-agent: *\n");
    Files.writeString(pub.resolve("build/assets/app-4f2a.js"), "console.log('hi')");
    Files.writeString(pub.resolve("build/assets/app-77aa.css"), "body{}");
    Files.writeString(pub.resolve("build/.vite/manifest.json"), "{}");
    Files.writeString(pub.resolve("docs/index.html"), "<h1>Docs</h1>");
    Files.writeString(pub.resolve("my file.svg"), "<svg/>");
    Files.writeString(pub.resolve(".env"), "SECRET=1");
    Files.writeString(pub.resolve("about"), "a file named like a route");
    Files.writeString(dir.resolve("outside.txt"), "not public");
    return pub;
  }

  private static Application app(Path pub, AtomicInteger middlewareRuns) {
    return Application.configure(Env.of(Map.of("APP_ENV", "testing", "APP_PUBLIC_DIR", pub.toString())))
        .withMiddleware(m -> m.alias("count", (request, next) -> {
          middlewareRuns.incrementAndGet();
          return next.handle(request).withHeader("X-Counted", "yes");
        }))
        .withRouting(r -> {
          r.get("/about", request -> Response.text("the route"));
          r.post("/robots.txt", request -> Response.text("posted"));
          r.prefix("/v2").middleware("count").group(v2 -> {
            v2.get("/ping", request -> Response.text("pong"));
            v2.fallback(request -> Response.text("v2 fallback for " + request.path()).withStatus(404));
          });
          r.middleware("count").group(web -> web.fallback(request -> {
            if (request.path().equals("/teapot")) {
              return Response.text("fallback page");
            }
            throw HttpException.notFound();
          }));
        })
        .build();
  }

  @Test
  void servesPublicFilesToRequestsThatMatchNoRoute(@TempDir Path dir) throws Exception {
    AtomicInteger runs = new AtomicInteger();
    try (Application app = app(publicDir(dir), runs)) {
      TestClient http = TestClient.of(app);

      TestResponse robots = http.get("/robots.txt").assertOk();
      assertThat(robots.text()).isEqualTo("User-agent: *\n");
      assertThat(robots.header("Content-Type")).isEqualTo("text/plain; charset=utf-8");
      assertThat(robots.header("X-Content-Type-Options")).isEqualTo("nosniff");
      assertThat(robots.header("Cache-Control")).isNull();
      assertThat(robots.header("ETag")).startsWith("W/\"");

      // Vite's hashed files never change, so browsers may keep them.
      TestResponse script = http.get("/build/assets/app-4f2a.js").assertOk();
      assertThat(script.text()).isEqualTo("console.log('hi')");
      assertThat(script.header("Content-Type")).isEqualTo("text/javascript; charset=utf-8");
      assertThat(script.header("Cache-Control")).isEqualTo("public, max-age=31536000, immutable");
      assertThat(http.get("/build/assets/app-77aa.css").header("Content-Type"))
          .isEqualTo("text/css; charset=utf-8");

      // A directory answers with its index.html; an encoded name is decoded.
      assertThat(http.get("/docs").text()).isEqualTo("<h1>Docs</h1>");
      assertThat(http.get("/docs/").text()).isEqualTo("<h1>Docs</h1>");
      assertThat(http.get("/my%20file.svg").assertOk().header("Content-Type")).isEqualTo("image/svg+xml");

      // HEAD gets the headers and the length without the body.
      TestResponse head = http.head("/robots.txt").assertOk();
      assertThat(head.text()).isEmpty();
      assertThat(head.header("Content-Length")).isEqualTo("14");

      // A route wins over a file of the same name, and other methods never read files.
      assertThat(http.get("/about").text()).isEqualTo("the route");
      assertThat(http.post("/robots.txt", "").text()).isEqualTo("posted");
      http.delete("/robots.txt").assertStatus(405);
      // No middleware ran for any file.
      assertThat(runs).hasValue(0);
    }
  }

  @Test
  void answersNotModifiedWhenTheBrowserHasTheFileAndReadsAChangedFileAgain(@TempDir Path dir)
      throws Exception {
    Path pub = publicDir(dir);
    try (Application app = app(pub, new AtomicInteger())) {
      TestClient http = TestClient.of(app);
      String etag = http.get("/robots.txt").header("ETag");
      assertThat(etag).isNotNull();

      TestResponse unchanged = http.withHeader("If-None-Match", etag).get("/robots.txt").assertStatus(304);
      assertThat(unchanged.text()).isEmpty();
      assertThat(unchanged.header("ETag")).isEqualTo(etag);
      http.withHeader("If-None-Match", "\"other\", " + etag.substring(2)).get("/robots.txt").assertStatus(304);
      http.withHeader("If-None-Match", "\"other\"").get("/robots.txt").assertOk();

      Files.writeString(pub.resolve("robots.txt"), "User-agent: *\nDisallow: /admin\n");
      Files.setLastModifiedTime(pub.resolve("robots.txt"), FileTime.from(Instant.parse("2030-01-01T00:00:00Z")));
      TestResponse changed = http.withHeader("If-None-Match", etag).get("/robots.txt").assertOk();
      assertThat(changed.text()).endsWith("Disallow: /admin\n");
      assertThat(changed.header("ETag")).isNotEqualTo(etag);

      // A file that is gone is gone, though a copy was kept in memory.
      http.get("/build/assets/app-77aa.css").assertOk();
      Files.delete(pub.resolve("build/assets/app-77aa.css"));
      http.get("/build/assets/app-77aa.css").assertNotFound();
    }
  }

  @Test
  void neverServesHiddenFilesOrAnythingOutsideThePublicDirectory(@TempDir Path dir) throws Exception {
    try (Application app = app(publicDir(dir), new AtomicInteger())) {
      for (String path : new String[] {
          "/.env",
          "/build/.vite/manifest.json",
          "/../outside.txt",
          "/docs/../../outside.txt",
          "/%2e%2e/outside.txt",
          "/docs/%2e%2e%2f%2e%2e%2foutside.txt",
          "/..%5coutside.txt",
          "//robots.txt",
          "/robots.txt%00.js",
          "/build",
          "/%zz"}) {
        Response response = app.handle(Request.of(Method.GET, path));
        assertThat(response.status()).as(path).isEqualTo(404);
        assertThat(new String(response.bodyBytes(), StandardCharsets.UTF_8)).as(path)
            .doesNotContain("SECRET").doesNotContain("not public").doesNotContain("{}");
      }
    }
  }

  @Test
  void fallbacksAnswerUnmatchedGetRequestsUnderTheirPrefixWithTheirMiddleware(@TempDir Path dir)
      throws Exception {
    AtomicInteger runs = new AtomicInteger();
    try (Application app = app(publicDir(dir), runs)) {
      TestClient http = TestClient.of(app);

      assertThat(http.get("/teapot").assertOk().assertHeader("X-Counted", "yes").text())
          .isEqualTo("fallback page");
      // The fallback's exception is rendered inside its middleware, as a route's would be.
      http.get("/nowhere").assertNotFound().assertHeader("X-Counted", "yes");
      // The longest prefix answers, and only for paths under it.
      assertThat(http.get("/v2/users/7").assertNotFound().text()).isEqualTo("v2 fallback for /v2/users/7");
      assertThat(http.get("/v2").text()).isEqualTo("v2 fallback for /v2");
      assertThat(http.get("/v22").assertNotFound().text()).doesNotContain("v2 fallback");
      assertThat(http.head("/teapot").assertOk().text()).isEmpty();
      assertThat(runs).hasValue(6);
      // The root fallback leaves /api alone: a JSON 404, and none of its middleware.
      http.get("/api/users").assertNotFound().assertHeaderMissing("X-Counted")
          .assertJsonPath("message", "Not Found");
      http.get("/api").assertNotFound().assertHeaderMissing("X-Counted");
      http.get("/apis").assertNotFound().assertHeader("X-Counted", "yes");
      assertThat(runs).hasValue(7);

      // Other methods get a plain 404 and run none of the fallback's middleware; a file wins
      // over the fallback; a route that exists for another method is still a 405.
      http.post("/teapot", "").assertNotFound().assertHeaderMissing("X-Counted");
      assertThat(http.get("/robots.txt").assertHeaderMissing("X-Counted").text()).startsWith("User-agent");
      http.post("/v2/ping", "").assertStatus(405);
      assertThat(runs).hasValue(7);
    }
  }

  @Test
  void anApplicationWithoutAPublicDirectoryOrFallbackAnswers404(@TempDir Path dir) {
    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing", "APP_PUBLIC_DIR", dir.resolve("none").toString())))
        .withRouting(r -> r.get("/", request -> Response.text("home")))
        .build()) {
      TestClient.of(app).get("/robots.txt").assertNotFound();
    }
    assertThatThrownBy(() -> Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withRouting(r -> {
          r.fallback(request -> Response.text("one"));
          r.fallback(request -> Response.text("two"));
        })
        .build())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("the fallback under / is defined twice");
  }
}
