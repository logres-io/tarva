package dev.tarva.foundation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.http.Headers;
import dev.tarva.http.HeadersBuilder;
import dev.tarva.http.HttpException;
import dev.tarva.http.Method;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ApplicationTest {

  private Application app;

  @AfterEach
  void close() {
    if (app != null) {
      app.close();
    }
  }

  private TestClient client(ApplicationBuilder builder) {
    app = builder.build();
    return TestClient.of(app);
  }

  private static ApplicationBuilder configure(Map<String, String> env) {
    return Application.configure(Env.of(env));
  }

  @Test
  void runsGlobalThenGroupThenRouteMiddleware() {
    StringBuilder trail = new StringBuilder();
    TestClient http = client(configure(Map.of())
        .withMiddleware(m -> m
            .append((req, next) -> { trail.append("global "); return next.handle(req); })
            .alias("route", (req, next) -> { trail.append("route "); return next.handle(req); }))
        .withRouting(r -> r.middleware((req, next) -> {
          trail.append("group ");
          return next.handle(req).withHeader("X-Group", "yes");
        }).group(g -> g.get("/", req -> {
          trail.append("handler");
          return Response.text("ok");
        }).middleware("route"))));

    http.get("/").assertOk().assertSee("ok").assertHeader("X-Group", "yes");
    assertThat(trail).hasToString("global group route handler");
  }

  @Test
  void globalMiddlewareSeesUnmatchedRequestsToo() {
    TestClient http = client(configure(Map.of())
        .withMiddleware(m -> m.append((req, next) -> next.handle(req).withHeader("X-Seen", "1"))));

    http.get("/nowhere").assertNotFound().assertHeader("X-Seen", "1");
  }

  @Test
  void rendersErrorsAsJsonOrHtml() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.post("/things", req -> Response.text("stored"))));

    http.withHeader("Accept", "application/json").get("/missing")
        .assertNotFound()
        .assertJsonPath("message", "Not Found");
    http.get("/missing").assertNotFound().assertSee("<h1>404</h1><p>Not Found</p>");
    http.get("/things")
        .assertStatus(405)
        .assertHeader("Allow", "POST");
  }

  @Test
  void hidesCrashDetailsUnlessDebugIsOn() {
    ApplicationBuilder quiet = configure(Map.of())
        .withRouting(r -> r.get("/api/boom", req -> { throw new IllegalStateException("db down"); }));
    client(quiet).get("/api/boom")
        .assertStatus(500)
        .assertJsonPath("message", "Server Error")
        .assertDontSee("db down");
    app.close();

    ApplicationBuilder loud = configure(Map.of("APP_DEBUG", "true"))
        .withRouting(r -> r.get("/api/boom", req -> { throw new IllegalStateException("db down"); }));
    client(loud).get("/api/boom")
        .assertStatus(500)
        .assertJsonPath("message", "db down")
        .assertJsonPath("error", "java.lang.IllegalStateException")
        .assertJsonHas("trace.0");
  }

  @Test
  void httpExceptionsKeepStatusAndMessage() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.get("/api/teapot", req -> { throw new HttpException(422, "Bad shape."); })));

    http.get("/api/teapot").assertStatus(422)
        .assertJsonPath("message", "Bad shape.");
  }

  @Test
  void keepsAPlainRequestIdAndReplacesAnOddOne() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.get("/", req -> Response.text(Current.requestId()))));

    http.withHeader("X-Request-Id", "abc-123").get("/")
        .assertHeader("X-Request-Id", "abc-123").assertSee("abc-123");
    String made = http.withHeader("X-Request-Id", "<script>").get("/").header("X-Request-Id");
    assertThat(made).matches("[0-9a-f]{16}");
  }

  @Test
  void headAnswersWithTheGetLengthAndNoBody() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.get("/doc", req -> Response.text("12345"))));

    var head = http.head("/doc").assertOk().assertHeader("Content-Length", "5");
    assertThat(head.text()).isEmpty();
  }

  @Test
  void anXhrRequestWantsJsonOnlyWhenItAcceptsAnything() {
    Request plain = Request.of(Method.GET, "/posts");
    assertThat(plain.wantsJson()).isFalse();
    assertThat(Request.of(Method.GET, "/api/posts").wantsJson()).isTrue();
    assertThat(withHeaders("Accept", "application/json").wantsJson()).isTrue();
    assertThat(withHeaders("Accept", "application/problem+json").wantsJson()).isTrue();
    // jQuery and axios send Accept: */* with X-Requested-With; they get JSON, as in Laravel.
    assertThat(withHeaders("X-Requested-With", "XMLHttpRequest").wantsJson()).isTrue();
    assertThat(withHeaders("X-Requested-With", "XMLHttpRequest", "Accept", "text/plain, */*").wantsJson())
        .isTrue();
    // Inertia's client asks for HTML over XHR, so its validation errors redirect back.
    assertThat(withHeaders(
            "X-Requested-With", "XMLHttpRequest",
            "X-Inertia", "true",
            "Accept", "text/html, application/xhtml+xml")
        .wantsJson()).isFalse();
  }

  private static Request withHeaders(String... pairs) {
    HeadersBuilder headers = Headers.builder(pairs.length / 2);
    for (int i = 0; i < pairs.length; i += 2) {
      headers.add(pairs[i], pairs[i + 1]);
    }
    return Request.of(Method.GET, "/posts", headers.build(), new byte[0], "127.0.0.1");
  }

  @Test
  void readsJsonBodiesAndRejectsBadOnes() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.post("/api/greet", req ->
            Response.json(new GreetingBody("hello " + req.json(GreetingBody.class).greeting())))));

    http.json(Method.POST, "/api/greet", Map.of("greeting", "Ada"))
        .assertOk().assertJsonPath("greeting", "hello Ada");
    http.send(Method.POST, "/api/greet", "{nope".getBytes(), "application/json")
        .assertStatus(400).assertJsonPath("message", "The JSON body is malformed.");
  }

  @Test
  void servicesAreBoundInHandlersAndUseTheInjectedClock() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    TestClient http = client(configure(Map.of())
        .withClock(clock)
        .withServices(TestServices.KEY, ctx -> new TestServices("hi", ctx.clock()))
        .withRouting(r -> r.get("/now", req ->
            Response.text(TestServices.KEY.get().greeting() + " " + TestServices.KEY.get().clock().instant()))));

    http.get("/now").assertSee("hi 2026-01-01T00:00:00Z");
    clock.advance(Duration.ofHours(1));
    http.get("/now").assertSee("2026-01-01T01:00:00Z");
    assertThatThrownBy(TestServices.KEY::get).hasMessageContaining("not bound here");
  }

  @Test
  void laterServicesCanReadEarlierOnes() throws Exception {
    ServiceKey<String> second = ServiceKey.create("second");
    app = configure(Map.of())
        .withServices(TestServices.KEY, ctx -> new TestServices("first", ctx.clock()))
        .withServices(second, ctx -> ctx.service(TestServices.KEY).greeting() + "+second")
        .build();

    assertThat(app.call(second::get)).isEqualTo("first+second");
  }

  @Test
  void tasksRunTogetherOnVirtualThreadsWithServicesBound() {
    TestClient http = client(configure(Map.of())
        .withServices(TestServices.KEY, ctx -> new TestServices("svc", ctx.clock()))
        .withRouting(r -> r.get("/fan-out", req -> {
          List<String> parts = Tasks.all(
              () -> TestServices.KEY.get().greeting() + ":" + Thread.currentThread().isVirtual(),
              () -> Current.request().path());
          return Response.text(String.join(",", parts));
        })));

    http.get("/fan-out").assertOk().assertSee("svc:true,/fan-out");
  }

  @Test
  void aFailingTaskCancelsItsSiblings() {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch interrupted = new CountDownLatch(1);
    TestClient http = client(configure(Map.of())
        .withRouting(r -> r.get("/api/fail", req -> {
          Tasks.all(
              () -> {
                started.countDown();
                try {
                  Thread.sleep(10_000);
                } catch (InterruptedException e) {
                  interrupted.countDown();
                }
                return "slow";
              },
              () -> {
                started.await();
                throw new HttpException(409, "Conflict here.");
              });
          return Response.text("unreachable");
        })));

    http.get("/api/fail").assertStatus(409).assertJsonPath("message", "Conflict here.");
    assertThat(interrupted.getCount()).isZero();
  }

  @Test
  void computeRunsOnThePlatformCpuPool() {
    TestClient http = client(configure(Map.of("THREADS_CPU", "1"))
        .withServices(TestServices.KEY, ctx -> new TestServices("svc", ctx.clock()))
        .withRouting(r -> r.get("/cpu", req -> Response.text(Tasks.compute(() ->
            Thread.currentThread().getName() + " virtual=" + Thread.currentThread().isVirtual()
                + " " + TestServices.KEY.get().greeting())))));

    http.get("/cpu").assertSee("cpu-0 virtual=false svc");
  }

  @Test
  void backgroundWorkRunsAfterTheResponse() throws Exception {
    AtomicReference<String> seen = new AtomicReference<>();
    CountDownLatch done = new CountDownLatch(1);
    TestClient http = client(configure(Map.of())
        .withServices(TestServices.KEY, ctx -> new TestServices("bg", ctx.clock()))
        .withRouting(r -> r.get("/later", req -> {
          Tasks.background(() -> {
            seen.set(TestServices.KEY.get().greeting() + " inRequest=" + Current.inRequest());
            done.countDown();
          });
          return Response.noContent();
        })));

    http.get("/later").assertStatus(204);
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(seen.get()).isEqualTo("bg inRequest=false");
  }

  @Test
  void redirectsByRouteName() {
    TestClient http = client(configure(Map.of())
        .withRouting(r -> {
          r.get("/posts/{post}", req -> Response.text("post")).name("posts.show");
          r.get("/go", req -> Redirect.route("posts.show", "post", 9));
          r.get("/back", req -> Redirect.back("/home"));
        }));

    http.get("/go").assertRedirect("/posts/9");
    http.withHeader("Referer", "https://evil.example/x").get("/back").assertRedirect("/home");
    http.withHeader("Referer", "http://localhost/posts/9").get("/back")
        .assertRedirect("http://localhost/posts/9");
  }

  @Test
  void serveWithoutAServerSaysWhatToAdd() {
    app = configure(Map.of()).build();
    assertThatThrownBy(app::serve).hasMessageContaining("tarva-http-vertx");
  }

  @Test
  void closingTwiceRunsTheCloseHooksOnce() {
    app = configure(Map.of()).build();
    StringBuilder trail = new StringBuilder();
    app.onClose(() -> trail.append("first "));
    app.onClose(() -> trail.append("second "));

    app.close();
    app.close();

    assertThat(trail).hasToString("second first ");
  }
}
