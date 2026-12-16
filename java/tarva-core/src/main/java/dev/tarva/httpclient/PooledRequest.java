package dev.tarva.httpclient;

import dev.tarva.http.Method;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/// Fluent request builder returned by [HttpPool#as(String)] that schedules its terminal verb call
/// into the parent [HttpPool] for concurrent execution.
public final class PooledRequest {

  private final HttpPool pool;
  private final String key;
  private final PendingRequest pending;

  PooledRequest(HttpPool pool, String key, PendingRequest pending) {
    this.pool = pool;
    this.key = key;
    this.pending = pending;
  }

  private PooledRequest wrap(PendingRequest next) {
    return new PooledRequest(pool, key, next);
  }

  public PooledRequest baseUrl(String url) {
    return wrap(pending.baseUrl(url));
  }

  public PooledRequest urlParameters(String... pairs) {
    return wrap(pending.urlParameters(pairs));
  }

  public PooledRequest withUrlParameters(String... pairs) {
    return wrap(pending.withUrlParameters(pairs));
  }

  public PooledRequest withUrlParameters(Map<String, String> params) {
    return wrap(pending.withUrlParameters(params));
  }

  public PooledRequest query(String name, String value) {
    return wrap(pending.query(name, value));
  }

  public PooledRequest query(Map<String, String> params) {
    return wrap(pending.query(params));
  }

  public PooledRequest withQueryParameters(Map<String, String> params) {
    return wrap(pending.withQueryParameters(params));
  }

  public PooledRequest header(String name, String value) {
    return wrap(pending.header(name, value));
  }

  public PooledRequest withHeader(String name, String value) {
    return wrap(pending.withHeader(name, value));
  }

  public PooledRequest headers(Map<String, String> map) {
    return wrap(pending.headers(map));
  }

  public PooledRequest withHeaders(Map<String, String> map) {
    return wrap(pending.withHeaders(map));
  }

  public PooledRequest replaceHeaders(Map<String, String> map) {
    return wrap(pending.replaceHeaders(map));
  }

  public PooledRequest accept(String contentType) {
    return wrap(pending.accept(contentType));
  }

  public PooledRequest acceptJson() {
    return wrap(pending.acceptJson());
  }

  public PooledRequest token(String bearerToken) {
    return wrap(pending.token(bearerToken));
  }

  public PooledRequest withToken(String token) {
    return wrap(pending.withToken(token));
  }

  public PooledRequest withToken(String token, String type) {
    return wrap(pending.withToken(token, type));
  }

  public PooledRequest basicAuth(String username, String password) {
    return wrap(pending.basicAuth(username, password));
  }

  public PooledRequest withBasicAuth(String username, String password) {
    return wrap(pending.withBasicAuth(username, password));
  }

  public PooledRequest userAgent(String ua) {
    return wrap(pending.userAgent(ua));
  }

  public PooledRequest withUserAgent(String ua) {
    return wrap(pending.withUserAgent(ua));
  }

  public PooledRequest withCookies(Map<String, String> cookies, String domain) {
    return wrap(pending.withCookies(cookies, domain));
  }

  public PooledRequest redactUrl() {
    return wrap(pending.redactUrl());
  }

  public PooledRequest asJson() {
    return wrap(pending.asJson());
  }

  public PooledRequest asForm() {
    return wrap(pending.asForm());
  }

  public PooledRequest asMultipart() {
    return wrap(pending.asMultipart());
  }

  public PooledRequest contentType(String contentType) {
    return wrap(pending.contentType(contentType));
  }

  public PooledRequest json(Object payload) {
    return wrap(pending.json(payload));
  }

  public PooledRequest form(Map<String, String> fields) {
    return wrap(pending.form(fields));
  }

  public PooledRequest attach(String field, Attachment attachment) {
    return wrap(pending.attach(field, attachment));
  }

  public PooledRequest body(byte[] content, String contentType) {
    return wrap(pending.body(content, contentType));
  }

  public PooledRequest withBody(String content, String contentType) {
    return wrap(pending.withBody(content, contentType));
  }

  public PooledRequest withBody(byte[] content, String contentType) {
    return wrap(pending.withBody(content, contentType));
  }

  public PooledRequest bodyFile(Path path, String contentType) {
    return wrap(pending.bodyFile(path, contentType));
  }

  public PooledRequest timeout(Duration duration) {
    return wrap(pending.timeout(duration));
  }

  public PooledRequest connectTimeout(Duration duration) {
    return wrap(pending.connectTimeout(duration));
  }

  public PooledRequest totalTimeout(Duration duration) {
    return wrap(pending.totalTimeout(duration));
  }

  public PooledRequest retry(int attempts, Duration... waits) {
    return wrap(pending.retry(attempts, waits));
  }

  public PooledRequest retry(int attempts, Duration wait, boolean throwOnFail) {
    return wrap(pending.retry(attempts, wait, throwOnFail));
  }

  public PooledRequest retryWhen(BiPredicate<Throwable, Integer> predicate) {
    return wrap(pending.retryWhen(predicate));
  }

  public PooledRequest throwOnRetryFailure(boolean throwOnFail) {
    return wrap(pending.throwOnRetryFailure(throwOnFail));
  }

  public PooledRequest ensureSuccessful() {
    return wrap(pending.ensureSuccessful());
  }

  public PooledRequest withoutRedirecting() {
    return wrap(pending.withoutRedirecting());
  }

  public PooledRequest maxRedirects(int max) {
    return wrap(pending.maxRedirects(max));
  }

  public PooledRequest withoutVerifying() {
    return wrap(pending.withoutVerifying());
  }

  public PooledRequest http3() {
    return wrap(pending.http3());
  }

  public PooledRequest sink(Path destination) {
    return wrap(pending.sink(destination));
  }

  public PooledRequest beforeSending(Consumer<OutgoingRequest> hook) {
    return wrap(pending.beforeSending(hook));
  }

  public PooledRequest afterResponse(Consumer<ClientResponse> hook) {
    return wrap(pending.afterResponse(hook));
  }

  // ---- Scheduling ------------------------------------------------------------------------

  public void get(String url) {
    pool.add(key, pending, Method.GET, url);
  }

  public void get(String url, Map<String, String> query) {
    pool.add(key, pending.query(query), Method.GET, url);
  }

  public void post(String url) {
    pool.add(key, pending, Method.POST, url);
  }

  public void post(String url, Object body) {
    pool.add(key, pending.withPayload(body), Method.POST, url);
  }

  public void put(String url) {
    pool.add(key, pending, Method.PUT, url);
  }

  public void put(String url, Object body) {
    pool.add(key, pending.withPayload(body), Method.PUT, url);
  }

  public void patch(String url) {
    pool.add(key, pending, Method.PATCH, url);
  }

  public void patch(String url, Object body) {
    pool.add(key, pending.withPayload(body), Method.PATCH, url);
  }

  public void delete(String url) {
    pool.add(key, pending, Method.DELETE, url);
  }

  public void delete(String url, Object body) {
    pool.add(key, pending.withPayload(body), Method.DELETE, url);
  }

  public void head(String url) {
    pool.add(key, pending, Method.HEAD, url);
  }

  public void send(Method method, String url) {
    pool.add(key, pending, method, url);
  }
}
