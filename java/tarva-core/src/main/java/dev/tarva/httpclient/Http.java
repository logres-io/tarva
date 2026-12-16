package dev.tarva.httpclient;

import dev.tarva.http.Method;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

/// Static entry point to the application's HTTP client (matching Laravel Go's `httpclient.*` and
/// Laravel's `Http::`).
public final class Http {

  private Http() {}

  private static PendingRequest base() {
    return HttpClientService.KEY.isBound()
        ? HttpClientService.KEY.get().request()
        : PendingRequest.defaults();
  }

  private static HttpFake requireFake() {
    HttpFake fake = HttpClientService.KEY.get().fake();
    if (fake == null) {
      throw new IllegalStateException(
          "no HttpFake is installed on the current application; call Http.fake() or HttpFake.on(app) first");
    }
    return fake;
  }

  // ---- URL & Query -----------------------------------------------------------------------

  public static PendingRequest baseUrl(String url) {
    return base().baseUrl(url);
  }

  public static PendingRequest urlParameters(String... pairs) {
    return base().urlParameters(pairs);
  }

  public static PendingRequest withUrlParameters(String... pairs) {
    return base().withUrlParameters(pairs);
  }

  public static PendingRequest withUrlParameters(Map<String, String> params) {
    return base().withUrlParameters(params);
  }

  public static PendingRequest query(String name, String value) {
    return base().query(name, value);
  }

  public static PendingRequest query(Map<String, String> params) {
    return base().query(params);
  }

  public static PendingRequest withQueryParameters(Map<String, String> params) {
    return base().withQueryParameters(params);
  }

  // ---- Auth & Headers --------------------------------------------------------------------

  public static PendingRequest header(String name, String value) {
    return base().header(name, value);
  }

  public static PendingRequest withHeader(String name, String value) {
    return base().withHeader(name, value);
  }

  public static PendingRequest headers(Map<String, String> map) {
    return base().headers(map);
  }

  public static PendingRequest withHeaders(Map<String, String> map) {
    return base().withHeaders(map);
  }

  public static PendingRequest replaceHeaders(Map<String, String> map) {
    return base().replaceHeaders(map);
  }

  public static PendingRequest accept(String contentType) {
    return base().accept(contentType);
  }

  public static PendingRequest acceptJson() {
    return base().acceptJson();
  }

  public static PendingRequest token(String bearerToken) {
    return base().token(bearerToken);
  }

  public static PendingRequest withToken(String token) {
    return base().withToken(token);
  }

  public static PendingRequest withToken(String token, String type) {
    return base().withToken(token, type);
  }

  public static PendingRequest basicAuth(String username, String password) {
    return base().basicAuth(username, password);
  }

  public static PendingRequest withBasicAuth(String username, String password) {
    return base().withBasicAuth(username, password);
  }

  public static PendingRequest userAgent(String ua) {
    return base().userAgent(ua);
  }

  public static PendingRequest withUserAgent(String ua) {
    return base().withUserAgent(ua);
  }

  public static PendingRequest withCookies(Map<String, String> cookies, String domain) {
    return base().withCookies(cookies, domain);
  }

  public static PendingRequest redactUrl() {
    return base().redactUrl();
  }

  // ---- Content & Body --------------------------------------------------------------------

  public static PendingRequest asJson() {
    return base().asJson();
  }

  public static PendingRequest asForm() {
    return base().asForm();
  }

  public static PendingRequest asMultipart() {
    return base().asMultipart();
  }

  public static PendingRequest contentType(String contentType) {
    return base().contentType(contentType);
  }

  public static PendingRequest json(Object payload) {
    return base().json(payload);
  }

  public static PendingRequest form(Map<String, String> fields) {
    return base().form(fields);
  }

  public static PendingRequest attach(String field, Attachment attachment) {
    return base().attach(field, attachment);
  }

  public static PendingRequest body(byte[] content, String contentType) {
    return base().body(content, contentType);
  }

  public static PendingRequest withBody(String content, String contentType) {
    return base().withBody(content, contentType);
  }

  public static PendingRequest withBody(byte[] content, String contentType) {
    return base().withBody(content, contentType);
  }

  public static PendingRequest bodyFile(Path path, String contentType) {
    return base().bodyFile(path, contentType);
  }

  // ---- Timeouts, Retries & Transport -----------------------------------------------------

  public static PendingRequest timeout(Duration duration) {
    return base().timeout(duration);
  }

  public static PendingRequest connectTimeout(Duration duration) {
    return base().connectTimeout(duration);
  }

  public static PendingRequest totalTimeout(Duration duration) {
    return base().totalTimeout(duration);
  }

  public static PendingRequest retry(int attempts, Duration... waits) {
    return base().retry(attempts, waits);
  }

  public static PendingRequest retry(int attempts, Duration wait, boolean throwOnFail) {
    return base().retry(attempts, wait, throwOnFail);
  }

  public static PendingRequest retryWhen(BiPredicate<Throwable, Integer> predicate) {
    return base().retryWhen(predicate);
  }

  public static PendingRequest throwOnRetryFailure(boolean throwOnFail) {
    return base().throwOnRetryFailure(throwOnFail);
  }

  public static PendingRequest ensureSuccessful() {
    return base().ensureSuccessful();
  }

  public static PendingRequest withoutRedirecting() {
    return base().withoutRedirecting();
  }

  public static PendingRequest maxRedirects(int max) {
    return base().maxRedirects(max);
  }

  public static PendingRequest withoutVerifying() {
    return base().withoutVerifying();
  }

  public static PendingRequest http3() {
    return base().http3();
  }

  public static PendingRequest sink(Path destination) {
    return base().sink(destination);
  }

  public static PendingRequest beforeSending(Consumer<OutgoingRequest> hook) {
    return base().beforeSending(hook);
  }

  public static PendingRequest afterResponse(Consumer<ClientResponse> hook) {
    return base().afterResponse(hook);
  }

  // ---- Execution -------------------------------------------------------------------------

  public static ClientResponse get(String url) {
    return base().get(url);
  }

  public static ClientResponse get(String url, Map<String, String> query) {
    return base().get(url, query);
  }

  public static ClientResponse post(String url) {
    return base().post(url);
  }

  public static ClientResponse post(String url, Object body) {
    return base().post(url, body);
  }

  public static ClientResponse put(String url) {
    return base().put(url);
  }

  public static ClientResponse put(String url, Object body) {
    return base().put(url, body);
  }

  public static ClientResponse patch(String url) {
    return base().patch(url);
  }

  public static ClientResponse patch(String url, Object body) {
    return base().patch(url, body);
  }

  public static ClientResponse delete(String url) {
    return base().delete(url);
  }

  public static ClientResponse delete(String url, Object body) {
    return base().delete(url, body);
  }

  public static ClientResponse head(String url) {
    return base().head(url);
  }

  public static ClientResponse send(Method method, String url) {
    return base().send(method, url);
  }

  public static <T> T getJson(String url, Class<T> type) {
    return base().getJson(url, type);
  }

  public static <T> T postJson(String url, Object body, Class<T> type) {
    return base().postJson(url, body, type);
  }

  public static <T> T putJson(String url, Object body, Class<T> type) {
    return base().putJson(url, body, type);
  }

  public static <T> T patchJson(String url, Object body, Class<T> type) {
    return base().patchJson(url, body, type);
  }

  public static <T> T deleteJson(String url, Class<T> type) {
    return base().deleteJson(url, type);
  }

  public static StreamedResponse stream(Method method, String url) {
    return base().stream(method, url);
  }

  /// Executes a batch of outbound requests concurrently on virtual threads, returning their
  /// [ClientResponse]s keyed by name (in registration order).
  public static Map<String, ClientResponse> pool(Consumer<HttpPool> configurator) {
    HttpPool pool = new HttpPool(base());
    configurator.accept(pool);
    return pool.execute();
  }

  // ---- Testing / Fake Shortcuts ----------------------------------------------------------

  /// Installs (or replaces) a fresh [HttpFake] on the current application.
  public static HttpFake fake() {
    HttpFake fake = HttpFake.create();
    HttpClientService.KEY.get().replaceFake(fake);
    return fake;
  }

  /// Installs (or replaces) a fresh [HttpFake] populated with `responses` on the current application.
  public static HttpFake fake(Map<String, FakeAnswer> responses) {
    HttpFake fake = HttpFake.create();
    for (Map.Entry<String, FakeAnswer> entry : responses.entrySet()) {
      fake.respond(entry.getKey(), entry.getValue());
    }
    HttpClientService.KEY.get().replaceFake(fake);
    return fake;
  }

  /// Prevents unmatched requests from reaching the real network on the current application's
  /// [HttpFake] (installing a fresh fake if none is active).
  public static HttpFake preventStrayRequests() {
    HttpClientService service = HttpClientService.KEY.get();
    HttpFake fake = service.fake();
    if (fake == null) {
      fake = HttpFake.create();
      service.replaceFake(fake);
    }
    return fake.preventStrayRequests();
  }

  public static HttpFake allowStrayRequests(String... patterns) {
    HttpClientService service = HttpClientService.KEY.get();
    HttpFake fake = service.fake();
    if (fake == null) {
      fake = HttpFake.create();
      service.replaceFake(fake);
    }
    return fake.allowStrayRequests(patterns);
  }

  public static void assertSent(Predicate<RecordedRequest> predicate) {
    requireFake().assertSent(predicate);
  }

  public static void assertNotSent(Predicate<RecordedRequest> predicate) {
    requireFake().assertNotSent(predicate);
  }

  public static void assertSentCount(int expected) {
    requireFake().assertSentCount(expected);
  }

  public static void assertNothingSent() {
    requireFake().assertNothingSent();
  }

  public static void assertSentInOrder(List<Predicate<RecordedRequest>> predicates) {
    requireFake().assertSentInOrder(predicates);
  }

  @SafeVarargs
  public static void assertSentInOrder(Predicate<RecordedRequest>... predicates) {
    List<Predicate<RecordedRequest>> list = new ArrayList<>(predicates.length);
    for (Predicate<RecordedRequest> predicate : predicates) {
      list.add(predicate);
    }
    requireFake().assertSentInOrder(list);
  }
}
