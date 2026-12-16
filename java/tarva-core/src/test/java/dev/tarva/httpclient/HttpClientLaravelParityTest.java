package dev.tarva.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Headers;
import dev.tarva.http.Method;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpClientLaravelParityTest {

  @Test
  void authHeadersCookiesUrlParamsAndQueryShortcuts() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        Http.fake(Map.of(
            "api.example.com/*", HttpFake.text("ok"),
            "other.example.org/*", HttpFake.text("other")))
            .preventStrayRequests();

        Http.withToken("tok-1")
            .withHeader("X-One", "1")
            .withHeaders(Map.of("X-Two", "2"))
            .withUserAgent("CustomAgent/2.0")
            .withUrlParameters("org", "tarva")
            .withUrlParameters(Map.of("id", "42"))
            .withQueryParameters(Map.of("page", "3"))
            .get("https://api.example.com/{org}/items/{id}", Map.of("sort", "asc"));

        Http.withToken("custom-key", "Token")
            .get("https://api.example.com/custom-auth");

        Http.withBasicAuth("alice", "s3cr3t")
            .get("https://api.example.com/basic");

        Http.replaceHeaders(Map.of("X-Only", "yes"))
            .get("https://api.example.com/replaced");

        PendingRequest withCookies = Http.withCookies(
            Map.of("session", "abc", "theme", "dark"),
            ".example.com");
        withCookies.get("https://api.example.com/cookies");
        withCookies.get("https://other.example.org/no-cookies");

        Http.assertSentCount(6);
        Http.assertSent(req ->
            req.url().equals("https://api.example.com/tarva/items/42?page=3&sort=asc")
                && req.hasHeader("Authorization", "Bearer tok-1")
                && req.hasHeader("X-One", "1")
                && req.hasHeader("X-Two", "2")
                && req.hasHeader("User-Agent", "CustomAgent/2.0"));
        Http.assertSent(req ->
            req.url().equals("https://api.example.com/custom-auth")
                && req.hasHeader("Authorization", "Token custom-key"));

        String expectedBasic = "Basic " + Base64.getEncoder()
            .encodeToString("alice:s3cr3t".getBytes(StandardCharsets.UTF_8));
        Http.assertSent(req ->
            req.url().equals("https://api.example.com/basic")
                && req.hasHeader("Authorization", expectedBasic));

        Http.assertSent(req ->
            req.url().equals("https://api.example.com/replaced")
                && req.hasHeader("X-Only", "yes")
                && !req.hasHeader("User-Agent"));

        Http.assertSent(req ->
            req.url().equals("https://api.example.com/cookies")
                && req.hasHeader("Cookie")
                && req.header("Cookie").contains("session=abc")
                && req.header("Cookie").contains("theme=dark"));

        Http.assertSent(req ->
            req.url().equals("https://other.example.org/no-cookies")
                && !req.hasHeader("Cookie"));
      });
    }
  }

  @Test
  void bodyFormatsVerbPayloadOverloadsAndStaticJsonVerbs() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        Http.fake(Map.of(
            "api.example.com/*",
            HttpFake.json(new GitHubProfile("ada", "Ada"))));

        // Default JSON payload on post/put/patch/delete
        Http.post("https://api.example.com/post-json", new GitHubProfile("p", "Post"));
        Http.put("https://api.example.com/put-json", Map.of("k", "put"));
        Http.patch("https://api.example.com/patch-json", Map.of("k", "patch"));
        Http.delete("https://api.example.com/delete-json", Map.of("reason", "cleanup"));

        // Form payload via asForm()
        Http.asForm().post("https://api.example.com/form", Map.of("grant_type", "client_credentials"));

        // Multipart payload via asMultipart()
        Map<String, Object> multipartBody = new LinkedHashMap<>();
        multipartBody.put("title", "Q4");
        multipartBody.put("file", Attachment.of("hello".getBytes(StandardCharsets.UTF_8), "hi.txt"));
        Http.asMultipart().post("https://api.example.com/multi", multipartBody);

        // Custom contentType preserved for JSON body & withBody overloads
        Http.contentType("application/merge-patch+json")
            .patch("https://api.example.com/merge", Map.of("active", true));
        Http.withBody("<ping/>", "application/xml").post("https://api.example.com/xml-str");
        Http.withBody("raw".getBytes(StandardCharsets.UTF_8), "text/plain")
            .post("https://api.example.com/raw-bytes");
        Http.asJson().post("https://api.example.com/empty-json");

        // Static putJson / patchJson / deleteJson
        assertThat(Http.putJson("https://api.example.com/j1", Map.of("a", 1), GitHubProfile.class))
            .isEqualTo(new GitHubProfile("ada", "Ada"));
        assertThat(Http.patchJson("https://api.example.com/j2", Map.of("a", 2), GitHubProfile.class))
            .isEqualTo(new GitHubProfile("ada", "Ada"));
        assertThat(Http.deleteJson("https://api.example.com/j3", GitHubProfile.class))
            .isEqualTo(new GitHubProfile("ada", "Ada"));

        Http.assertSent(req -> req.url().endsWith("/post-json")
            && req.method() == Method.POST
            && req.isJson()
            && !req.isForm()
            && !req.isMultipart()
            && req.json(GitHubProfile.class).login().equals("p"));
        Http.assertSent(req -> req.url().endsWith("/put-json")
            && req.method() == Method.PUT
            && req.isJson()
            && "put".equals(req.data().get("k")));
        Http.assertSent(req -> req.url().endsWith("/patch-json")
            && req.method() == Method.PATCH
            && req.isJson()
            && "patch".equals(req.data().get("k")));
        Http.assertSent(req -> req.url().endsWith("/delete-json")
            && req.method() == Method.DELETE
            && req.isJson()
            && "cleanup".equals(req.data().get("reason")));
        Http.assertSent(req -> req.url().endsWith("/form")
            && req.isForm()
            && !req.isJson()
            && "client_credentials".equals(req.data().get("grant_type")));
        Http.assertSent(req -> req.url().endsWith("/multi")
            && req.isMultipart()
            && req.hasFile("file", "hi.txt")
            && req.text().contains("Q4"));
        Http.assertSent(req -> req.url().endsWith("/merge")
            && req.hasHeader("Content-Type", "application/merge-patch+json")
            && req.isJson());
        Http.assertSent(req -> req.url().endsWith("/xml-str")
            && req.hasHeader("Content-Type", "application/xml")
            && req.text().equals("<ping/>"));
        Http.assertSent(req -> req.url().endsWith("/raw-bytes")
            && req.hasHeader("Content-Type", "text/plain")
            && req.text().equals("raw"));
        Http.assertSent(req -> req.url().endsWith("/empty-json") && req.isJson());
        Http.assertSent(req -> req.url().endsWith("/j1") && req.method() == Method.PUT);
        Http.assertSent(req -> req.url().endsWith("/j2") && req.method() == Method.PATCH);
        Http.assertSent(req -> req.url().endsWith("/j3") && req.method() == Method.DELETE);
      });
    }
  }

  @Test
  void retryThrowOnFailureFalseAndStaticRetryWhen() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        Http.fake(Map.of(
            "api.retry.test/always-500", HttpFake.status(500).withBody("down"),
            "api.retry.test/stop-on-400", HttpFake.sequence(
                HttpFake.status(400).withBody("bad"),
                HttpFake.text("never"))));

        ClientResponse failed = Http.retry(3, Duration.ofMillis(5), false)
            .get("https://api.retry.test/always-500");
        assertThat(failed.status()).isEqualTo(500);
        assertThat(failed.text()).isEqualTo("down");

        ClientResponse stopped = Http.retryWhen((err, attempt) -> err instanceof HttpConnectionException)
            .retry(3, Duration.ofMillis(5), false)
            .get("https://api.retry.test/stop-on-400");
        assertThat(stopped.badRequest()).isTrue();

        // 3 attempts for always-500 + 1 attempt for stop-on-400
        Http.assertSentCount(4);
      });
    }
  }

  @Test
  void poolRunsConcurrentlyWithFakeAndTracePropagation() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      CountDownLatch bothInFlight = new CountDownLatch(2);
      TraceContext trace = TraceContext.createRoot();

      app.run(() -> {
        Http.fake(Map.of(
            "api.example.com/users", HttpFake.callback(req -> {
              bothInFlight.countDown();
              try {
                assertThat(bothInFlight.await(3, TimeUnit.SECONDS)).isTrue();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return HttpFake.json(List.of(new GitHubProfile("u1", "User One")));
            }),
            "api.example.com/orders", HttpFake.callback(req -> {
              bothInFlight.countDown();
              try {
                assertThat(bothInFlight.await(3, TimeUnit.SECONDS)).isTrue();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return HttpFake.json(Map.of("count", 5, "auth", req.header("Authorization")));
            }),
            "api.example.com/notes", HttpFake.status(201).withBody("created")));

        Map<String, ClientResponse> responses = ScopedValue.where(Tracer.CURRENT, trace).call(() ->
            Http.pool(pool -> {
              pool.as("users").get("https://api.example.com/users");
              pool.as("orders").withToken("secret-key").get("https://api.example.com/orders");
              pool.as("note").post("https://api.example.com/notes", Map.of("body", "hi"));
            }));

        assertThat(responses.keySet()).containsExactly("users", "orders", "note");
        assertThat(responses.get("users").jsonList(GitHubProfile.class))
            .containsExactly(new GitHubProfile("u1", "User One"));
        assertThat(responses.get("orders").jsonMap())
            .containsEntry("count", 5)
            .containsEntry("auth", "Bearer secret-key");
        assertThat(responses.get("note").created()).isTrue();

        // Every pooled request received the caller's W3C traceparent header
        Http.assertSentCount(3);
        Http.assertSent(req -> req.url().endsWith("/users")
            && req.hasHeader("traceparent", trace.toTraceparent()));
        Http.assertSent(req -> req.url().endsWith("/orders")
            && req.hasHeader("traceparent", trace.toTraceparent()));
        Http.assertSent(req -> req.url().endsWith("/notes")
            && req.hasHeader("traceparent", trace.toTraceparent()));

        // Duplicate pool keys are rejected
        assertThatThrownBy(() -> Http.pool(pool -> {
          pool.as("dup").get("https://api.example.com/notes");
          pool.as("dup").get("https://api.example.com/notes");
        })).isInstanceOf(IllegalArgumentException.class);
      });
    }
  }

  @Test
  void clientResponseStatusControlDecodeAndCookieHelpers() {
    assertThat(resp(200).ok()).isTrue();
    assertThat(resp(201).created()).isTrue();
    assertThat(resp(202).accepted()).isTrue();
    assertThat(resp(204).noContent()).isTrue();
    assertThat(resp(301).movedPermanently()).isTrue();
    assertThat(resp(302).found()).isTrue();
    assertThat(resp(400).badRequest()).isTrue();
    assertThat(resp(401).unauthorized()).isTrue();
    assertThat(resp(402).paymentRequired()).isTrue();
    assertThat(resp(403).forbidden()).isTrue();
    assertThat(resp(404).notFound()).isTrue();
    assertThat(resp(408).requestTimeout()).isTrue();
    assertThat(resp(409).conflict()).isTrue();
    assertThat(resp(422).unprocessableEntity()).isTrue();
    assertThat(resp(429).tooManyRequests()).isTrue();

    // throwIf / throwUnless on 200 OK never throws
    ClientResponse ok = resp(200);
    assertThat(ok.throwIf(true)).isSameAs(ok);
    assertThat(ok.throwUnless(false)).isSameAs(ok);
    assertThat(ok.throwIf(r -> true)).isSameAs(ok);
    assertThat(ok.throwUnless(r -> false)).isSameAs(ok);

    // throwIf / throwUnless on 404 & 500
    ClientResponse notFound = resp(404);
    assertThat(notFound.throwIf(false)).isSameAs(notFound);
    assertThat(notFound.throwIf(ClientResponse::serverError)).isSameAs(notFound);
    assertThat(notFound.throwUnless(ClientResponse::notFound)).isSameAs(notFound);
    assertThatThrownBy(() -> notFound.throwIf(true)).isInstanceOf(HttpStatusException.class);
    assertThatThrownBy(() -> notFound.throwIf(ClientResponse::notFound))
        .isInstanceOf(HttpStatusException.class);
    assertThatThrownBy(() -> notFound.throwUnless(false)).isInstanceOf(HttpStatusException.class);
    assertThatThrownBy(() -> notFound.throwUnless(ClientResponse::serverError))
        .isInstanceOf(HttpStatusException.class);

    // onError invokes callback only when failed()
    List<Integer> errors = new ArrayList<>();
    ok.onError(r -> errors.add(r.status()));
    notFound.onError(r -> errors.add(r.status()));
    resp(503).onError(r -> errors.add(r.status()));
    assertThat(errors).containsExactly(404, 503);

    // cookies() with multi-value Set-Cookie headers via FakeResponse.withAddedHeader
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        Http.fake(Map.of(
            "api.example.com/login", HttpFake.json(Map.of("ok", true, "items", List.of(1, 2)))
                .withAddedHeader("Set-Cookie", "sid=xyz123; Path=/; HttpOnly; Secure")
                .withAddedHeader("Set-Cookie", "prefs=dark; SameSite=Lax"),
            "api.example.com/list", HttpFake.json(List.of(
                new GitHubProfile("a", "Alice"),
                new GitHubProfile("b", "Bob"))),
            "api.example.com/bad-json", HttpFake.text("not-json")));

        ClientResponse login = Http.get("https://api.example.com/login");
        assertThat(login.cookies()).containsExactlyInAnyOrderEntriesOf(
            Map.of("sid", "xyz123", "prefs", "dark"));
        Map<String, @Nullable Object> decodedMap = login.jsonMap();
        assertThat(decodedMap.get("ok")).isEqualTo(true);

        List<GitHubProfile> list = Http.get("https://api.example.com/list")
            .jsonList(GitHubProfile.class);
        assertThat(list).containsExactly(
            new GitHubProfile("a", "Alice"),
            new GitHubProfile("b", "Bob"));

        ClientResponse bad = Http.get("https://api.example.com/bad-json");
        assertThatThrownBy(() -> bad.jsonList(GitHubProfile.class))
            .isInstanceOf(HttpDecodeException.class);
        assertThatThrownBy(bad::jsonMap).isInstanceOf(HttpDecodeException.class);
      });
    }
  }

  @Test
  void fakeAssertionsInOrderReplaceAndReset() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      // HttpFake.on(app) still rejects double installation
      HttpFake.on(app);
      assertThatThrownBy(() -> HttpFake.on(app)).isInstanceOf(IllegalStateException.class);

      // HttpFake.replace(app) cleanly replaces
      HttpFake replaced = HttpFake.replace(app);
      assertThat(replaced).isNotNull();

      app.run(() -> {
        // Http.fake() replaces cleanly and starts empty
        Http.fake();
        Http.assertNothingSent();

        Http.get("https://first.test/1");
        Http.post("https://second.test/2");
        Http.delete("https://third.test/3");

        Http.assertSentInOrder(
            req -> req.url().equals("https://first.test/1") && req.method() == Method.GET,
            req -> req.url().equals("https://second.test/2") && req.method() == Method.POST,
            req -> req.url().equals("https://third.test/3") && req.method() == Method.DELETE);

        assertThatThrownBy(() -> Http.assertSentInOrder(
            req -> req.url().equals("https://second.test/2"),
            req -> req.url().equals("https://first.test/1"),
            req -> req.url().equals("https://third.test/3")))
            .isInstanceOf(AssertionError.class);

        assertThatThrownBy(() -> Http.assertSentInOrder(List.of(
            req -> req.url().equals("https://first.test/1"))))
            .isInstanceOf(AssertionError.class);
      });

      // Reset clears the fake
      HttpFake.reset(app);
      app.run(() ->
          assertThatThrownBy(Http::assertNothingSent).isInstanceOf(IllegalStateException.class));
    }
  }

  @Test
  void manualRedirectsAndSinkWithFake(@TempDir Path tempDir) throws Exception {
    Application app = Application.configure(Env.of(Map.of())).build();
    Path outFile = tempDir.resolve("nested/result.txt");
    try (app) {
      app.run(() -> {
        Http.fake(Map.of(
            "origin.test/start", HttpFake.status(303)
                .withHeader("Location", "https://other.test/next"),
            "other.test/next", HttpFake.status(302)
                .withHeader("Location", "/done"),
            "other.test/done", HttpFake.text("downloaded-payload")))
            .preventStrayRequests();

        ClientResponse res = Http.withToken("secret")
            .withCookies(Map.of("sid", "1"), "origin.test")
            .maxRedirects(2)
            .sink(outFile)
            .post("https://origin.test/start", Map.of("x", 1));

        assertThat(res.ok()).isTrue();
        assertThat(res.body()).isEmpty();

        // 303 switched POST -> GET and cross-origin stripped Authorization and Cookie
        Http.assertSentInOrder(
            req -> req.url().equals("https://origin.test/start")
                && req.method() == Method.POST
                && req.hasHeader("Authorization")
                && req.hasHeader("Cookie"),
            req -> req.url().equals("https://other.test/next")
                && req.method() == Method.GET
                && !req.hasHeader("Authorization")
                && !req.hasHeader("Cookie")
                && req.body().length == 0,
            req -> req.url().equals("https://other.test/done")
                && req.method() == Method.GET);
      });
      assertThat(Files.readString(outFile)).isEqualTo("downloaded-payload");
    }
  }

  @Test
  void realLoopbackRedirectsSinkWithoutVerifyingAndHttp3(@TempDir Path tempDir) throws Exception {
    AtomicInteger finalHits = new AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/hop1", exchange -> {
      exchange.getResponseHeaders().add("Location", "/hop2");
      exchange.sendResponseHeaders(302, -1);
      exchange.close();
    });
    server.createContext("/hop2", exchange -> {
      exchange.getResponseHeaders().add("Location", "/final");
      exchange.sendResponseHeaders(302, -1);
      exchange.close();
    });
    server.createContext("/final", exchange -> {
      finalHits.incrementAndGet();
      byte[] body = "streamed-file-contents".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "text/plain");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream out = exchange.getResponseBody()) {
        out.write(body);
      }
    });
    server.start();

    int port = server.getAddress().getPort();
    String base = "http://127.0.0.1:" + port;
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      app.run(() -> {
        // withoutRedirecting() stops immediately on 302
        ClientResponse noRedirect = Http.withoutRedirecting().get(base + "/hop1");
        assertThat(noRedirect.found()).isTrue();
        assertThat(noRedirect.header("Location")).isEqualTo("/hop2");

        // maxRedirects(1) follows /hop1 -> /hop2 and stops at /hop2
        ClientResponse oneHop = Http.maxRedirects(1).get(base + "/hop1");
        assertThat(oneHop.found()).isTrue();
        assertThat(oneHop.header("Location")).isEqualTo("/final");

        // maxRedirects(2) reaches /final and writes directly to sink
        Path sinkPath = tempDir.resolve("live-download.txt");
        ClientResponse twoHops = Http.maxRedirects(2).sink(sinkPath).get(base + "/hop1");
        assertThat(twoHops.ok()).isTrue();
        assertThat(twoHops.body()).isEmpty();
        try {
          assertThat(Files.readString(sinkPath)).isEqualTo("streamed-file-contents");
        } catch (Exception e) {
          throw new RuntimeException(e);
        }

        // Default follows redirects and sink writes directly via BodyHandlers.ofFile
        Path directSink = tempDir.resolve("direct-download.txt");
        ClientResponse defaultRedirect = Http.connectTimeout(Duration.ofSeconds(3))
            .sink(directSink)
            .get(base + "/hop1");
        assertThat(defaultRedirect.ok()).isTrue();
        try {
          assertThat(Files.readString(directSink)).isEqualTo("streamed-file-contents");
        } catch (Exception e) {
          throw new RuntimeException(e);
        }

        // withoutVerifying() and http3() build distinct cached clients without breaking loopback HTTP
        ClientResponse insecure = Http.withoutVerifying().get(base + "/final");
        assertThat(insecure.ok()).isTrue();
        assertThat(insecure.text()).isEqualTo("streamed-file-contents");

        ClientResponse h3 = Http.http3().get(base + "/final");
        assertThat(h3.ok()).isTrue();
        assertThat(h3.text()).isEqualTo("streamed-file-contents");
      });
      assertThat(finalHits.get()).isEqualTo(4);
    } finally {
      server.stop(0);
    }
  }

  private static ClientResponse resp(int status) {
    return new ClientResponse(status, Headers.empty(), new byte[0], "https://example.test");
  }
}
