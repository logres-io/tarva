package dev.tarva.httpclient;

import dev.tarva.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Per-application HTTP client fake for tests (matching Laravel Go's `httpclienttest`), recording
/// every outbound request and answering without touching the network.
public final class HttpFake {

  private final List<FakeRule> rules = new CopyOnWriteArrayList<>();
  private final List<String> allowedStrays = new CopyOnWriteArrayList<>();
  private final List<RecordedExchange> exchanges = new CopyOnWriteArrayList<>();
  private volatile boolean preventStrays;

  private HttpFake() {}

  /// Installs a fresh [HttpFake] on `app`. Throws if a fake is already installed on `app`.
  public static HttpFake on(Application app) {
    HttpFake fake = new HttpFake();
    app.run(() -> HttpClientService.KEY.get().installFake(fake));
    return fake;
  }

  /// Installs a fresh [HttpFake] on `app`, replacing any previously installed fake.
  public static HttpFake replace(Application app) {
    HttpFake fake = new HttpFake();
    app.run(() -> HttpClientService.KEY.get().replaceFake(fake));
    return fake;
  }

  /// Removes any installed [HttpFake] from `app`.
  public static void reset(Application app) {
    app.run(() -> HttpClientService.KEY.get().replaceFake(null));
  }

  static HttpFake create() {
    return new HttpFake();
  }

  public static FakeResponse status(int status) {
    return FakeResponse.status(status);
  }

  public static FakeResponse text(String body) {
    return FakeResponse.text(body);
  }

  public static FakeResponse json(Object value) {
    return FakeResponse.json(value);
  }

  public static FakeConnectionFailure failedConnection() {
    return new FakeConnectionFailure("connection failed (faked)", false);
  }

  public static FakeConnectionFailure timeoutFailure() {
    return new FakeConnectionFailure("request timed out (faked)", true);
  }

  public static FakeSequence sequence(FakeAnswer... answers) {
    return new FakeSequence(List.of(answers));
  }

  public static FakeCallback callback(Function<RecordedRequest, FakeAnswer> fn) {
    return new FakeCallback(fn);
  }

  /// Registers a URL wildcard pattern (`*` matches anything). First matching pattern wins.
  public HttpFake respond(String pattern, FakeAnswer answer) {
    rules.add(new FakeRule(pattern, answer));
    return this;
  }

  /// Causes any request not matching a registered pattern to fail with [StrayRequestException].
  public HttpFake preventStrayRequests() {
    this.preventStrays = true;
    return this;
  }

  /// Lets requests matching `patterns` pass through to the real network even when
  /// [#preventStrayRequests()] is active.
  public HttpFake allowStrayRequests(String... patterns) {
    for (String p : patterns) {
      allowedStrays.add(p);
    }
    return this;
  }

  /// Returns the faked response, or `null` when allowed through to the real network.
  @Nullable ClientResponse handle(RecordedRequest request) {
    for (FakeRule rule : rules) {
      if (UrlMatcher.matches(rule.pattern(), request.url())) {
        return evaluate(request, rule.answer());
      }
    }
    for (String allowed : allowedStrays) {
      if (UrlMatcher.matches(allowed, request.url())) {
        return null;
      }
    }
    if (preventStrays) {
      throw new StrayRequestException(
          "unexpected HTTP request: " + request.method() + " " + request.url());
    }
    ClientResponse ok = FakeResponse.status(200).toClientResponse(request.url());
    exchanges.add(new RecordedExchange(request, ok));
    return ok;
  }

  private ClientResponse evaluate(RecordedRequest request, FakeAnswer answer) {
    return switch (answer) {
      case FakeResponse r -> {
        ClientResponse cr = r.toClientResponse(request.url());
        exchanges.add(new RecordedExchange(request, cr));
        yield cr;
      }
      case FakeConnectionFailure f -> {
        exchanges.add(new RecordedExchange(request, null));
        throw new HttpConnectionException(f.message(), f.timeout());
      }
      case FakeSequence seq -> evaluate(request, seq.next(request.method().name(), request.url()));
      case FakeCallback cb -> evaluate(request, cb.handler().apply(request));
    };
  }

  // ---- Assertions ------------------------------------------------------------------------

  public HttpFake assertSent(Predicate<RecordedRequest> predicate) {
    for (RecordedExchange e : exchanges) {
      if (predicate.test(e.request())) {
        return this;
      }
    }
    throw new AssertionError("expected an HTTP request matching predicate, but none of "
        + exchanges.size() + " recorded request(s) matched");
  }

  public HttpFake assertNotSent(Predicate<RecordedRequest> predicate) {
    for (RecordedExchange e : exchanges) {
      if (predicate.test(e.request())) {
        throw new AssertionError(
            "expected no HTTP request matching predicate, but found "
                + e.request().method() + " " + e.request().url());
      }
    }
    return this;
  }

  public HttpFake assertSentCount(int expected) {
    if (exchanges.size() != expected) {
      throw new AssertionError(
          "expected " + expected + " HTTP request(s) to be sent, but got " + exchanges.size());
    }
    return this;
  }

  public HttpFake assertNothingSent() {
    return assertSentCount(0);
  }

  /// Verifies that the recorded requests match `predicates` in exact order and count.
  public HttpFake assertSentInOrder(List<Predicate<RecordedRequest>> predicates) {
    assertSentCount(predicates.size());
    for (int i = 0; i < predicates.size(); i++) {
      RecordedRequest req = exchanges.get(i).request();
      if (!predicates.get(i).test(req)) {
        throw new AssertionError(
            "expected HTTP request #" + (i + 1) + " to match predicate, but got "
                + req.method() + " " + req.url());
      }
    }
    return this;
  }

  /// Verifies that the recorded requests match `predicates` in exact order and count.
  @SafeVarargs
  public final HttpFake assertSentInOrder(Predicate<RecordedRequest>... predicates) {
    List<Predicate<RecordedRequest>> list = new ArrayList<>(predicates.length);
    for (Predicate<RecordedRequest> predicate : predicates) {
      list.add(predicate);
    }
    return assertSentInOrder(list);
  }

  public List<RecordedRequest> sent() {
    List<RecordedRequest> out = new ArrayList<>(exchanges.size());
    for (RecordedExchange e : exchanges) {
      out.add(e.request());
    }
    return List.copyOf(out);
  }

  public List<RecordedExchange> recorded() {
    return List.copyOf(exchanges);
  }
}
