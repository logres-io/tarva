package dev.tarva.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Method;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HttpClientTest {

  @Test
  void http3NeedsAJdkThatHasIt() {
    PendingRequest request = PendingRequest.defaults();
    if (Runtime.version().feature() >= 26) {
      assertThat(HttpClientService.requireHttp3().name()).isEqualTo("HTTP_3");
      assertThat(request.http3()).isNotNull();
    } else {
      assertThatThrownBy(request::http3)
          .isInstanceOf(UnsupportedOperationException.class)
          .hasMessageContaining("HTTP/3 is not available on Java");
    }
    assertThat(HttpClientService.findVersion("HTTP_9")).isNull();
  }

  @Test
  void fakeResponsesUrlParamsHeadersAuthMultipartHooksAndAssertions() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      HttpFake fake = HttpFake.on(app)
          .respond("api.github.com/repos/*", HttpFake.json(new GitHubProfile("taylorotwell", "Taylor")))
          .respond("api.example.com/upload", HttpFake.status(201))
          .respond("api.example.com/auth", HttpFake.callback(req ->
              req.hasHeader("Authorization", "Bearer top-secret")
                  ? HttpFake.text("authorized")
                  : HttpFake.status(401)))
          .respond("hooks.slack.com/*", HttpFake.status(500).withBody("boom"))
          .preventStrayRequests();

      List<Integer> observedStatuses = new ArrayList<>();

      app.run(() -> {
        // Reusable template with baseUrl, URL parameter encoding (prevents path traversal), query
        PendingRequest github = Http.baseUrl("https://api.github.com")
            .acceptJson()
            .beforeSending(req -> req.setHeader("X-Signed", "yes"))
            .afterResponse(res -> observedStatuses.add(res.status()));

        GitHubProfile profile = github
            .urlParameters("owner", "../evil", "repo", "tarva")
            .query("ref", "main")
            .getJson("/repos/{owner}/{repo}", GitHubProfile.class);
        assertThat(profile).isEqualTo(new GitHubProfile("taylorotwell", "Taylor"));

        // Dynamic callback checking Authorization header
        assertThat(Http.token("top-secret").get("https://api.example.com/auth").text())
            .isEqualTo("authorized");
        assertThat(Http.token("wrong").get("https://api.example.com/auth").status())
            .isEqualTo(401);

        // Multipart attachment + form field
        ClientResponse uploaded = Http
            .attach("report", Attachment.of("csv,data".getBytes(StandardCharsets.UTF_8), "q3.csv"))
            .form(Map.of("quarter", "Q3"))
            .post("https://api.example.com/upload");
        assertThat(uploaded.status()).isEqualTo(201);

        // Redact URL keeps secret path out of error messages
        assertThatThrownBy(() -> Http.redactUrl().ensureSuccessful()
            .post("https://hooks.slack.com/services/T000/B000/SECRET_TOKEN"))
            .isInstanceOf(HttpStatusException.class)
            .hasMessageContaining("https://hooks.slack.com")
            .hasMessageNotContaining("SECRET_TOKEN");

        // Stray request blocked
        assertThatThrownBy(() -> Http.get("https://unmatched.example.org/test"))
            .isInstanceOf(StrayRequestException.class);
      });

      assertThat(observedStatuses).containsExactly(200);
      fake.assertSentCount(5);
      fake.assertSent(req ->
          req.url().equals("https://api.github.com/repos/..%2Fevil/tarva?ref=main")
              && req.hasHeader("X-Signed", "yes"));
      fake.assertSent(req -> req.hasFile("report", "q3.csv"));
      fake.assertNotSent(req -> req.url().contains("unmatched.example.org"));
    }
  }

  @Test
  void retriesSequenceRetryWhenAndRetryAfterBudget() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      HttpFake fake = HttpFake.on(app)
          .respond("api.retry.test/flaky", HttpFake.sequence(
              HttpFake.failedConnection(),
              HttpFake.status(503),
              HttpFake.json(new GitHubProfile("ada", "Ada"))))
          .respond("api.retry.test/too-long", HttpFake.sequence(
              HttpFake.status(429).withHeader("Retry-After", "3600"),
              HttpFake.text("never reached")))
          .respond("api.retry.test/conn-only", HttpFake.sequence(
              HttpFake.status(400),
              HttpFake.text("should not retry")));

      app.run(() -> {
        GitHubProfile profile = Http.retry(3, Duration.ofMillis(10))
            .getJson("https://api.retry.test/flaky", GitHubProfile.class);
        assertThat(profile.login()).isEqualTo("ada");

        // Retry-After exceeding totalTimeout stops retrying immediately
        assertThatThrownBy(() -> Http.retry(3, Duration.ofMillis(10))
            .totalTimeout(Duration.ofSeconds(5))
            .get("https://api.retry.test/too-long"))
            .isInstanceOf(HttpStatusException.class)
            .extracting(e -> ((HttpStatusException) e).status())
            .isEqualTo(429);

        // retryWhen restricting retries to connection errors stops on 400
        assertThatThrownBy(() -> Http.retry(3, Duration.ofMillis(10))
            .retryWhen((err, attempt) -> err instanceof HttpConnectionException)
            .get("https://api.retry.test/conn-only"))
            .isInstanceOf(HttpStatusException.class);
      });

      // 3 for flaky + 1 for too-long + 1 for conn-only = 5
      fake.assertSentCount(5);
    }
  }

  @Test
  void streamsServerSentEventsFromFakedResponse() {
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      HttpFake.on(app).respond("api.openai.com/*", HttpFake.text(
          "event: chunk\nid: 1\ndata: {\"login\":\"a\",\"name\":\"Hel\"}\n\n"
              + "data: {\"login\":\"b\",\"name\":\"lo!\"}\n\n"
              + "data: [DONE]\n\n")
          .withHeader("Content-Type", "text/event-stream"));

      app.run(() -> {
        try (StreamedResponse stream = Http.ensureSuccessful()
            .stream(Method.POST, "https://api.openai.com/v1/chat")) {
          List<SseEvent> events = stream.events();
          assertThat(events).hasSize(3);
          assertThat(events.get(0).event()).isEqualTo("chunk");
          assertThat(events.get(0).id()).isEqualTo("1");
          assertThat(events.get(0).json(GitHubProfile.class).name()).isEqualTo("Hel");
          assertThat(events.get(1).json(GitHubProfile.class).name()).isEqualTo("lo!");
          assertThat(events.get(2).data()).isEqualTo("[DONE]");
        }
      });
    }
  }

  @Test
  void realLoopbackHttpRequestRunsThroughJdk27ClientOnVirtualThreads() throws Exception {
    AtomicInteger hits = new AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/ping", exchange -> {
      hits.incrementAndGet();
      byte[] body = "{\"login\":\"live\",\"name\":\"Loopback\"}".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream out = exchange.getResponseBody()) {
        out.write(body);
      }
    });
    server.start();

    int port = server.getAddress().getPort();
    Application app = Application.configure(Env.of(Map.of())).build();
    try (app) {
      // Allow loopback through even with an active fake
      HttpFake.on(app)
          .preventStrayRequests()
          .allowStrayRequests("http://127.0.0.1:" + port + "/*");

      GitHubProfile profile = app.call(() ->
          Http.getJson("http://127.0.0.1:" + port + "/ping", GitHubProfile.class));
      assertThat(profile).isEqualTo(new GitHubProfile("live", "Loopback"));
      assertThat(hits.get()).isEqualTo(1);
    } finally {
      server.stop(0);
    }
  }
}
