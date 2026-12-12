package io.belac.larajava.httpclient;

import io.belac.larajava.http.Method;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;

/// Static entry point to the application's HTTP client (matching Laravel Go's `httpclient.*` and
/// Laravel's `Http::`).
public final class Http {

  private Http() {}

  private static PendingRequest base() {
    return HttpClientService.KEY.isBound()
        ? HttpClientService.KEY.get().request()
        : PendingRequest.defaults();
  }

  public static PendingRequest baseUrl(String url) {
    return base().baseUrl(url);
  }

  public static PendingRequest urlParameters(String... pairs) {
    return base().urlParameters(pairs);
  }

  public static PendingRequest query(String name, String value) {
    return base().query(name, value);
  }

  public static PendingRequest query(Map<String, String> params) {
    return base().query(params);
  }

  public static PendingRequest header(String name, String value) {
    return base().header(name, value);
  }

  public static PendingRequest headers(Map<String, String> map) {
    return base().headers(map);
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

  public static PendingRequest basicAuth(String username, String password) {
    return base().basicAuth(username, password);
  }

  public static PendingRequest userAgent(String ua) {
    return base().userAgent(ua);
  }

  public static PendingRequest redactUrl() {
    return base().redactUrl();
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

  public static PendingRequest bodyFile(Path path, String contentType) {
    return base().bodyFile(path, contentType);
  }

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

  public static PendingRequest ensureSuccessful() {
    return base().ensureSuccessful();
  }

  public static PendingRequest beforeSending(Consumer<OutgoingRequest> hook) {
    return base().beforeSending(hook);
  }

  public static PendingRequest afterResponse(Consumer<ClientResponse> hook) {
    return base().afterResponse(hook);
  }

  public static ClientResponse get(String url) {
    return base().get(url);
  }

  public static ClientResponse post(String url) {
    return base().post(url);
  }

  public static ClientResponse put(String url) {
    return base().put(url);
  }

  public static ClientResponse patch(String url) {
    return base().patch(url);
  }

  public static ClientResponse delete(String url) {
    return base().delete(url);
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

  public static StreamedResponse stream(Method method, String url) {
    return base().stream(method, url);
  }
}
