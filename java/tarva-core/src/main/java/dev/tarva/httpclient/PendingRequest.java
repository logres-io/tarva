package dev.tarva.httpclient;

import dev.tarva.http.Headers;
import dev.tarva.http.HeadersBuilder;
import dev.tarva.http.Method;
import dev.tarva.json.Json;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Immutable fluent builder for outbound HTTP requests. Safe to store in `Services` as a reusable
/// API template; every option returns a new instance.
public final class PendingRequest {

  private static final Logger LOG = LoggerFactory.getLogger(PendingRequest.class);
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
  private static final String DEFAULT_USER_AGENT = "Tarva/0.1";
  private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";
  private static final String JSON_CONTENT_TYPE = "application/json";

  private final @Nullable String baseUrl;
  private final Map<String, String> urlParams;
  private final Map<String, String> queryParams;
  private final Map<String, String> headers;
  private final List<RequestCookie> cookies;
  private final BodyFormat bodyFormat;
  private final Map<String, String> formFields;
  private final Map<String, Attachment> attachments;
  private final @Nullable byte[] rawBody;
  private final @Nullable Path bodyFile;
  private final @Nullable String bodyContentType;
  private final Duration timeout;
  private final Duration connectTimeout;
  private final @Nullable Duration totalTimeout;
  private final int maxAttempts;
  private final List<Duration> retryDelays;
  private final @Nullable BiPredicate<Throwable, Integer> retryWhen;
  private final boolean throwOnRetryFailure;
  private final boolean ensureSuccessful;
  private final boolean redactUrl;
  private final boolean followRedirects;
  private final @Nullable Integer maxRedirects;
  private final boolean verifyTls;
  private final boolean http3;
  private final @Nullable Path sink;
  private final List<Consumer<OutgoingRequest>> beforeHooks;
  private final List<Consumer<ClientResponse>> afterHooks;

  private PendingRequest(
      @Nullable String baseUrl,
      Map<String, String> urlParams,
      Map<String, String> queryParams,
      Map<String, String> headers,
      List<RequestCookie> cookies,
      BodyFormat bodyFormat,
      Map<String, String> formFields,
      Map<String, Attachment> attachments,
      @Nullable byte[] rawBody,
      @Nullable Path bodyFile,
      @Nullable String bodyContentType,
      Duration timeout,
      Duration connectTimeout,
      @Nullable Duration totalTimeout,
      int maxAttempts,
      List<Duration> retryDelays,
      @Nullable BiPredicate<Throwable, Integer> retryWhen,
      boolean throwOnRetryFailure,
      boolean ensureSuccessful,
      boolean redactUrl,
      boolean followRedirects,
      @Nullable Integer maxRedirects,
      boolean verifyTls,
      boolean http3,
      @Nullable Path sink,
      List<Consumer<OutgoingRequest>> beforeHooks,
      List<Consumer<ClientResponse>> afterHooks) {
    this.baseUrl = baseUrl;
    this.urlParams = copyOrdered(urlParams);
    this.queryParams = copyOrdered(queryParams);
    this.headers = copyOrdered(headers);
    this.cookies = List.copyOf(cookies);
    this.bodyFormat = bodyFormat;
    this.formFields = copyOrdered(formFields);
    this.attachments = copyOrdered(attachments);
    this.rawBody = rawBody;
    this.bodyFile = bodyFile;
    this.bodyContentType = bodyContentType;
    this.timeout = timeout;
    this.connectTimeout = connectTimeout;
    this.totalTimeout = totalTimeout;
    this.maxAttempts = maxAttempts;
    this.retryDelays = List.copyOf(retryDelays);
    this.retryWhen = retryWhen;
    this.throwOnRetryFailure = throwOnRetryFailure;
    this.ensureSuccessful = ensureSuccessful;
    this.redactUrl = redactUrl;
    this.followRedirects = followRedirects;
    this.maxRedirects = maxRedirects;
    this.verifyTls = verifyTls;
    this.http3 = http3;
    this.sink = sink;
    this.beforeHooks = List.copyOf(beforeHooks);
    this.afterHooks = List.copyOf(afterHooks);
  }

  static PendingRequest defaults() {
    return new PendingRequest(
        null, Map.of(), Map.of(), Map.of("User-Agent", DEFAULT_USER_AGENT),
        List.of(), BodyFormat.JSON, Map.of(), Map.of(), null, null, null,
        DEFAULT_TIMEOUT, DEFAULT_CONNECT_TIMEOUT, null,
        1, List.of(), null, true, false, false,
        true, null, true, false, null,
        List.of(), List.of());
  }

  // ---- URL & Query -----------------------------------------------------------------------

  public PendingRequest baseUrl(String url) {
    return new PendingRequest(
        url, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  /// Sets `{name}` / `{+name}` template parameters as name, value pairs.
  public PendingRequest urlParameters(String... pairs) {
    if (pairs.length % 2 != 0) {
      throw new IllegalArgumentException("urlParameters takes name, value pairs");
    }
    Map<String, String> next = new LinkedHashMap<>(urlParams);
    for (int i = 0; i < pairs.length; i += 2) {
      next.put(pairs[i], pairs[i + 1]);
    }
    return new PendingRequest(
        baseUrl, next, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest withUrlParameters(String... pairs) {
    return urlParameters(pairs);
  }

  public PendingRequest withUrlParameters(Map<String, String> params) {
    Map<String, String> next = new LinkedHashMap<>(urlParams);
    next.putAll(params);
    return new PendingRequest(
        baseUrl, next, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest query(String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(queryParams);
    next.put(name, value);
    return new PendingRequest(
        baseUrl, urlParams, next, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest query(Map<String, String> params) {
    Map<String, String> next = new LinkedHashMap<>(queryParams);
    next.putAll(params);
    return new PendingRequest(
        baseUrl, urlParams, next, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest withQueryParameters(Map<String, String> params) {
    return query(params);
  }

  // ---- Auth & Headers --------------------------------------------------------------------

  public PendingRequest header(String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(headers);
    next.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
    next.put(name, value);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, next, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest withHeader(String name, String value) {
    return header(name, value);
  }

  public PendingRequest headers(Map<String, String> map) {
    PendingRequest current = this;
    for (Map.Entry<String, String> e : map.entrySet()) {
      current = current.header(e.getKey(), e.getValue());
    }
    return current;
  }

  public PendingRequest withHeaders(Map<String, String> map) {
    return headers(map);
  }

  /// Replaces all currently configured headers (including defaults such as `User-Agent`).
  public PendingRequest replaceHeaders(Map<String, String> map) {
    Map<String, String> next = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, String> e : map.entrySet()) {
      next.entrySet().removeIf(existing -> existing.getKey().equalsIgnoreCase(e.getKey()));
      next.put(e.getKey(), e.getValue());
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, next, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest accept(String contentType) {
    return header("Accept", contentType);
  }

  public PendingRequest acceptJson() {
    return accept(JSON_CONTENT_TYPE);
  }

  public PendingRequest token(String bearerToken) {
    return withToken(bearerToken, "Bearer");
  }

  public PendingRequest withToken(String token) {
    return withToken(token, "Bearer");
  }

  public PendingRequest withToken(String token, String type) {
    return header("Authorization", type + " " + token);
  }

  public PendingRequest basicAuth(String username, String password) {
    String encoded = Base64.getEncoder()
        .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    return header("Authorization", "Basic " + encoded);
  }

  public PendingRequest withBasicAuth(String username, String password) {
    return basicAuth(username, password);
  }

  public PendingRequest userAgent(String ua) {
    return header("User-Agent", ua);
  }

  public PendingRequest withUserAgent(String ua) {
    return userAgent(ua);
  }

  /// Attaches cookies sent via the `Cookie` header to requests matching `domain` (or subdomains).
  public PendingRequest withCookies(Map<String, String> newCookies, String domain) {
    String normalizedDomain = normalizeDomain(domain);
    List<RequestCookie> next = new ArrayList<>(cookies.size() + newCookies.size());
    for (RequestCookie existing : cookies) {
      if (!(existing.domain().equals(normalizedDomain)
          && newCookies.containsKey(existing.name()))) {
        next.add(existing);
      }
    }
    for (Map.Entry<String, String> entry : newCookies.entrySet()) {
      next.add(new RequestCookie(entry.getKey(), entry.getValue(), normalizedDomain));
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, next, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest redactUrl() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, true,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  // ---- Content & Body --------------------------------------------------------------------

  public PendingRequest asJson() {
    Map<String, String> nextHeaders = putHeaderIgnoreCase(headers, "Content-Type", JSON_CONTENT_TYPE);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, BodyFormat.JSON, formFields,
        attachments, rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout,
        maxAttempts, retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest asForm() {
    Map<String, String> nextHeaders = putHeaderIgnoreCase(headers, "Content-Type", FORM_CONTENT_TYPE);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, BodyFormat.FORM, formFields,
        attachments, rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout,
        maxAttempts, retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest asMultipart() {
    Map<String, String> nextHeaders = removeHeaderIgnoreCase(headers, "Content-Type");
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, BodyFormat.MULTIPART, formFields,
        attachments, rawBody, bodyFile, null, timeout, connectTimeout, totalTimeout,
        maxAttempts, retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest contentType(String contentType) {
    return header("Content-Type", contentType);
  }

  public PendingRequest json(Object payload) {
    Map<String, String> nextHeaders = removeContentTypeIfEquals(headers, FORM_CONTENT_TYPE);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, BodyFormat.JSON, Map.of(),
        Map.of(), Json.bytes(payload), null, JSON_CONTENT_TYPE, timeout, connectTimeout,
        totalTimeout, maxAttempts, retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful,
        redactUrl, followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest form(Map<String, String> fields) {
    Map<String, String> next = new LinkedHashMap<>(formFields);
    next.putAll(fields);
    Map<String, String> nextHeaders = removeContentTypeIfEquals(headers, JSON_CONTENT_TYPE);
    BodyFormat nextFormat = bodyFormat == BodyFormat.MULTIPART ? BodyFormat.MULTIPART : BodyFormat.FORM;
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, nextFormat, next, attachments,
        null, null, FORM_CONTENT_TYPE, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest attach(String field, Attachment attachment) {
    Map<String, Attachment> next = new LinkedHashMap<>(attachments);
    next.put(field, attachment);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, BodyFormat.MULTIPART, formFields, next,
        null, null, null, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest body(byte[] content, String contentType) {
    Map<String, String> nextHeaders = removeHeaderIgnoreCase(headers, "Content-Type");
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, bodyFormat, Map.of(), Map.of(),
        content, null, contentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest withBody(String content, String contentType) {
    return body(content.getBytes(StandardCharsets.UTF_8), contentType);
  }

  public PendingRequest withBody(byte[] content, String contentType) {
    return body(content, contentType);
  }

  public PendingRequest bodyFile(Path path, String contentType) {
    Map<String, String> nextHeaders = removeHeaderIgnoreCase(headers, "Content-Type");
    return new PendingRequest(
        baseUrl, urlParams, queryParams, nextHeaders, cookies, bodyFormat, Map.of(), Map.of(),
        null, path, contentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  // ---- Timeouts, Retries & Transport -----------------------------------------------------

  public PendingRequest timeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, duration, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest connectTimeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, duration, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest totalTimeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, duration, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest retry(int attempts, Duration... waits) {
    if (attempts < 1) {
      throw new IllegalArgumentException("retry attempts must be at least 1");
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, attempts,
        List.of(waits), retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest retry(int attempts, Duration wait, boolean throwOnFail) {
    if (attempts < 1) {
      throw new IllegalArgumentException("retry attempts must be at least 1");
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, attempts,
        List.of(wait), retryWhen, throwOnFail, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest retryWhen(BiPredicate<Throwable, Integer> predicate) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, predicate, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest throwOnRetryFailure(boolean throwOnFail) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnFail, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  public PendingRequest ensureSuccessful() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, true, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  /// Disables automatic redirect following (`HttpClient.Redirect.NEVER`).
  public PendingRequest withoutRedirecting() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        false, null, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  /// Follows HTTP redirects manually up to `max` hops (`0` disables redirecting).
  public PendingRequest maxRedirects(int max) {
    if (max < 0) {
      throw new IllegalArgumentException("maxRedirects must be >= 0");
    }
    if (max == 0) {
      return withoutRedirecting();
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        true, max, verifyTls, http3, sink, beforeHooks, afterHooks);
  }

  /// Disables TLS certificate and hostname verification for this request (dev/self-signed only).
  public PendingRequest withoutVerifying() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, false, http3, sink, beforeHooks, afterHooks);
  }

  /// Opts into HTTP/3 transport on JDK 27's [HttpClient].
  ///
  /// @throws UnsupportedOperationException on Java 25, which has no HTTP/3 client (this includes
  ///     GraalVM 25 native images)
  public PendingRequest http3() {
    HttpClientService.requireHttp3();
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, true, sink, beforeHooks, afterHooks);
  }

  /// Streams the response body directly to `destination` instead of buffering it in memory.
  public PendingRequest sink(Path destination) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, destination, beforeHooks, afterHooks);
  }

  public PendingRequest beforeSending(Consumer<OutgoingRequest> hook) {
    List<Consumer<OutgoingRequest>> next = new ArrayList<>(beforeHooks.size() + 1);
    next.addAll(beforeHooks);
    next.add(hook);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, next, afterHooks);
  }

  public PendingRequest afterResponse(Consumer<ClientResponse> hook) {
    List<Consumer<ClientResponse>> next = new ArrayList<>(afterHooks.size() + 1);
    next.addAll(afterHooks);
    next.add(hook);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, cookies, bodyFormat, formFields, attachments,
        rawBody, bodyFile, bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, throwOnRetryFailure, ensureSuccessful, redactUrl,
        followRedirects, maxRedirects, verifyTls, http3, sink, beforeHooks, next);
  }

  // ---- Execution -------------------------------------------------------------------------

  public ClientResponse get(String url) {
    return send(Method.GET, url);
  }

  public ClientResponse get(String url, Map<String, String> query) {
    return query(query).send(Method.GET, url);
  }

  public ClientResponse post(String url) {
    return send(Method.POST, url);
  }

  public ClientResponse post(String url, Object body) {
    return withPayload(body).send(Method.POST, url);
  }

  public ClientResponse put(String url) {
    return send(Method.PUT, url);
  }

  public ClientResponse put(String url, Object body) {
    return withPayload(body).send(Method.PUT, url);
  }

  public ClientResponse patch(String url) {
    return send(Method.PATCH, url);
  }

  public ClientResponse patch(String url, Object body) {
    return withPayload(body).send(Method.PATCH, url);
  }

  public ClientResponse delete(String url) {
    return send(Method.DELETE, url);
  }

  public ClientResponse delete(String url, Object body) {
    return withPayload(body).send(Method.DELETE, url);
  }

  public ClientResponse head(String url) {
    return send(Method.HEAD, url);
  }

  public <T> T getJson(String url, Class<T> type) {
    return ensureSuccessful().acceptJson().get(url).json(type);
  }

  public <T> T postJson(String url, Object body, Class<T> type) {
    return ensureSuccessful().acceptJson().json(body).post(url).json(type);
  }

  public <T> T putJson(String url, Object body, Class<T> type) {
    return ensureSuccessful().acceptJson().json(body).put(url).json(type);
  }

  public <T> T patchJson(String url, Object body, Class<T> type) {
    return ensureSuccessful().acceptJson().json(body).patch(url).json(type);
  }

  public <T> T deleteJson(String url, Class<T> type) {
    return ensureSuccessful().acceptJson().delete(url).json(type);
  }

  PendingRequest withPayload(Object body) {
    if (bodyFormat == BodyFormat.FORM && body instanceof Map<?, ?> map) {
      Map<String, String> fields = new LinkedHashMap<>(map.size());
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        fields.put(
            String.valueOf(entry.getKey()),
            entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
      }
      return form(fields);
    }
    if (bodyFormat == BodyFormat.MULTIPART && body instanceof Map<?, ?> map) {
      PendingRequest current = this;
      Map<String, String> fields = new LinkedHashMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        String key = String.valueOf(entry.getKey());
        Object val = entry.getValue();
        if (val instanceof Attachment att) {
          current = current.attach(key, att);
        } else {
          fields.put(key, val == null ? "" : String.valueOf(val));
        }
      }
      if (!fields.isEmpty()) {
        current = current.form(fields);
      }
      return current;
    }
    return json(body);
  }

  public ClientResponse send(Method method, String url) {
    return sendWith(HttpClientService.KEY.get(), method, url);
  }

  ClientResponse sendWith(HttpClientService service, Method method, String url) {
    String fullUrl = resolveUrl(url);
    String safeUrl = sanitizeForLog(fullUrl, redactUrl);
    Instant deadline = totalTimeout == null ? null : service.clock().instant().plus(totalTimeout);

    for (int attempt = 1; ; attempt++) {
      long started = System.nanoTime();
      try {
        ClientResponse response = executeOnce(service, method, fullUrl, safeUrl);
        for (Consumer<ClientResponse> hook : afterHooks) {
          hook.accept(response);
        }
        LOG.atDebug()
            .setMessage("http client response")
            .addKeyValue("method", method)
            .addKeyValue("url", safeUrl)
            .addKeyValue("status", response.status())
            .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000.0)
            .log();

        if (!response.successful() && (ensureSuccessful || maxAttempts > 1)) {
          HttpStatusException statusErr = new HttpStatusException(response);
          if (attempt < maxAttempts && shouldRetry(statusErr, attempt)) {
            Duration wait = computeRetryWait(attempt, response, service.clock(), deadline);
            if (wait != null) {
              sleepIfReal(service, wait);
              continue;
            }
          }
          if (ensureSuccessful || (maxAttempts > 1 && throwOnRetryFailure)) {
            throw statusErr;
          }
        }
        return response;
      } catch (HttpConnectionException connErr) {
        LOG.atDebug()
            .setMessage("http client connection error")
            .addKeyValue("method", method)
            .addKeyValue("url", safeUrl)
            .addKeyValue("timeout", connErr.isTimeout())
            .log();
        if (attempt < maxAttempts && shouldRetry(connErr, attempt)) {
          Duration wait = computeRetryWait(attempt, null, service.clock(), deadline);
          if (wait != null) {
            sleepIfReal(service, wait);
            continue;
          }
        }
        throw connErr;
      }
    }
  }

  /// Sends the request and returns a [StreamedResponse] without buffering the whole body.
  public StreamedResponse stream(Method method, String url) {
    HttpClientService service = HttpClientService.KEY.get();
    String fullUrl = resolveUrl(url);
    String safeUrl = sanitizeForLog(fullUrl, redactUrl);
    PreparedPayload payload = preparePayload(fullUrl);
    OutgoingRequest outgoing = new OutgoingRequest(method, fullUrl, payload.headers(), payload.bytes());
    for (Consumer<OutgoingRequest> hook : beforeHooks) {
      hook.accept(outgoing);
    }

    HttpFake fake = service.fake();
    if (fake != null) {
      RecordedRequest rec = new RecordedRequest(
          method, fullUrl, outgoing.headers(), payload.bytes(), payload.files());
      ClientResponse faked = fake.handle(rec);
      if (faked != null) {
        if (ensureSuccessful && !faked.successful()) {
          throw new HttpStatusException(faked);
        }
        return new StreamedResponse(
            faked.status(), faked.headers(), new ByteArrayInputStream(faked.body()), safeUrl);
      }
    }

    HttpRequest jdkReq = toJdkRequest(outgoing);
    try {
      HttpResponse<InputStream> res = service.jdkClient(clientConfigKey())
          .send(jdkReq, HttpResponse.BodyHandlers.ofInputStream());
      Headers resHeaders = toHeaders(res);
      if (ensureSuccessful && (res.statusCode() < 200 || res.statusCode() >= 300)) {
        byte[] errBytes;
        try (InputStream bodyStream = res.body()) {
          errBytes = bodyStream.readAllBytes();
        }
        throw new HttpStatusException(
            new ClientResponse(res.statusCode(), resHeaders, errBytes, safeUrl));
      }
      return new StreamedResponse(res.statusCode(), resHeaders, res.body(), safeUrl);
    } catch (HttpTimeoutException e) {
      throw new HttpConnectionException("request to " + safeUrl + " timed out", true, e);
    } catch (IOException e) {
      throw new HttpConnectionException("request to " + safeUrl + " failed: " + e.getMessage(), false, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HttpConnectionException("request to " + safeUrl + " interrupted", false, e);
    }
  }

  private ClientConfigKey clientConfigKey() {
    boolean clientRedirects = followRedirects && maxRedirects == null;
    return new ClientConfigKey(connectTimeout, clientRedirects, verifyTls, http3);
  }

  private ClientResponse executeOnce(
      HttpClientService service, Method method, String fullUrl, String safeUrl) {
    PreparedPayload payload = preparePayload(fullUrl);
    OutgoingRequest outgoing = new OutgoingRequest(method, fullUrl, payload.headers(), payload.bytes());
    for (Consumer<OutgoingRequest> hook : beforeHooks) {
      hook.accept(outgoing);
    }

    if (maxRedirects == null) {
      return sendSingleHop(service, outgoing, payload.files(), safeUrl, false);
    }

    int limit = maxRedirects;
    Method currentMethod = outgoing.method();
    String currentUrl = outgoing.url();
    String currentSafeUrl = safeUrl;
    Map<String, String> currentHeaders = new LinkedHashMap<>(outgoing.headers());
    byte[] currentBody = outgoing.body();
    Map<String, String> currentFiles = payload.files();

    for (int hop = 0; ; hop++) {
      boolean allowFollow = hop < limit;
      OutgoingRequest hopReq = new OutgoingRequest(currentMethod, currentUrl, currentHeaders, currentBody);
      ClientResponse response = sendSingleHop(service, hopReq, currentFiles, currentSafeUrl, allowFollow);
      if (!allowFollow || !isRedirectStatus(response.status())) {
        return response;
      }
      String location = response.header("Location");
      if (location == null || location.isBlank()) {
        return response;
      }
      URI prevUri = URI.create(currentUrl);
      URI nextUri = prevUri.resolve(location);
      if (!sameOrigin(prevUri, nextUri)) {
        removeHeaderInPlace(currentHeaders, "Authorization");
        removeHeaderInPlace(currentHeaders, "Cookie");
      }
      int status = response.status();
      if (status == 303 || ((status == 301 || status == 302) && currentMethod == Method.POST)) {
        currentMethod = Method.GET;
        currentBody = new byte[0];
        currentFiles = Map.of();
        removeHeaderInPlace(currentHeaders, "Content-Type");
        removeHeaderInPlace(currentHeaders, "Content-Length");
      }
      currentUrl = nextUri.toString();
      currentSafeUrl = sanitizeForLog(currentUrl, redactUrl);
    }
  }

  private ClientResponse sendSingleHop(
      HttpClientService service,
      OutgoingRequest outgoing,
      Map<String, String> files,
      String safeUrl,
      boolean skipSinkOnRedirect) {
    HttpFake fake = service.fake();
    if (fake != null) {
      RecordedRequest rec = new RecordedRequest(
          outgoing.method(), outgoing.url(), outgoing.headers(), outgoing.body(), files);
      ClientResponse faked = fake.handle(rec);
      if (faked != null) {
        if (sink != null && !(skipSinkOnRedirect && isRedirectWithLocation(faked))) {
          writeSinkBytes(sink, faked.body(), safeUrl);
          return new ClientResponse(faked.status(), faked.headers(), new byte[0], safeUrl);
        }
        return new ClientResponse(faked.status(), faked.headers(), faked.body(), safeUrl);
      }
    }

    HttpRequest jdkReq = toJdkRequest(outgoing);
    HttpClient client = service.jdkClient(clientConfigKey());
    try {
      if (sink != null && !skipSinkOnRedirect) {
        createParentDirectories(sink);
        HttpResponse<Path> res = client.send(jdkReq, HttpResponse.BodyHandlers.ofFile(sink));
        return new ClientResponse(res.statusCode(), toHeaders(res), new byte[0], safeUrl);
      }
      if (sink != null) {
        HttpResponse<InputStream> res = client.send(jdkReq, HttpResponse.BodyHandlers.ofInputStream());
        Headers resHeaders = toHeaders(res);
        boolean redirect = isRedirectStatus(res.statusCode())
            && resHeaders.first("Location") != null
            && !resHeaders.first("Location").isBlank();
        try (InputStream stream = res.body()) {
          if (!redirect) {
            createParentDirectories(sink);
            Files.copy(stream, sink, StandardCopyOption.REPLACE_EXISTING);
          }
        }
        return new ClientResponse(res.statusCode(), resHeaders, new byte[0], safeUrl);
      }
      HttpResponse<byte[]> res = client.send(jdkReq, HttpResponse.BodyHandlers.ofByteArray());
      return new ClientResponse(res.statusCode(), toHeaders(res), res.body(), safeUrl);
    } catch (HttpTimeoutException e) {
      throw new HttpConnectionException("request to " + safeUrl + " timed out", true, e);
    } catch (IOException e) {
      throw new HttpConnectionException(
          "request to " + safeUrl + " failed: " + e.getMessage(), false, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HttpConnectionException("request to " + safeUrl + " interrupted", false, e);
    }
  }

  private static void writeSinkBytes(Path destination, byte[] data, String safeUrl) {
    try {
      createParentDirectories(destination);
      Files.write(destination, data);
    } catch (IOException e) {
      throw new HttpConnectionException(
          "failed to write response from " + safeUrl + " to " + destination + ": " + e.getMessage(),
          false,
          e);
    }
  }

  private static void createParentDirectories(Path destination) throws IOException {
    Path parent = destination.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
  }

  private static boolean isRedirectStatus(int status) {
    return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
  }

  private static boolean isRedirectWithLocation(ClientResponse response) {
    if (!isRedirectStatus(response.status())) {
      return false;
    }
    String location = response.header("Location");
    return location != null && !location.isBlank();
  }

  private static boolean sameOrigin(URI a, URI b) {
    return Objects.equals(lowerOrNull(a.getScheme()), lowerOrNull(b.getScheme()))
        && Objects.equals(lowerOrNull(a.getHost()), lowerOrNull(b.getHost()))
        && effectivePort(a) == effectivePort(b);
  }

  private static @Nullable String lowerOrNull(@Nullable String s) {
    return s == null ? null : s.toLowerCase(Locale.ROOT);
  }

  private static int effectivePort(URI uri) {
    int port = uri.getPort();
    if (port >= 0) {
      return port;
    }
    String scheme = lowerOrNull(uri.getScheme());
    if ("https".equals(scheme)) {
      return 443;
    }
    if ("http".equals(scheme)) {
      return 80;
    }
    return -1;
  }

  private HttpRequest toJdkRequest(OutgoingRequest outgoing) {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(outgoing.url()));
    if (!timeout.isZero() && !timeout.isNegative()) {
      b.timeout(timeout);
    }
    for (Map.Entry<String, String> h : outgoing.headers().entrySet()) {
      b.header(h.getKey(), h.getValue());
    }
    HttpRequest.BodyPublisher pub = outgoing.body().length == 0
        ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofByteArray(outgoing.body());
    b.method(outgoing.method().name(), pub);
    return b.build();
  }

  private PreparedPayload preparePayload(String fullUrl) {
    Map<String, String> hdrs = new LinkedHashMap<>(headers);
    Map<String, String> files = new LinkedHashMap<>();
    byte[] bytes;
    if (!attachments.isEmpty() || (bodyFormat == BodyFormat.MULTIPART && !formFields.isEmpty())) {
      String boundary = "----TarvaBoundary" + UUID.randomUUID().toString().replace("-", "");
      bytes = MultipartEncoder.encode(boundary, formFields, attachments);
      removeHeaderInPlace(hdrs, "Content-Type");
      hdrs.put("Content-Type", "multipart/form-data; boundary=" + boundary);
      for (Map.Entry<String, Attachment> e : attachments.entrySet()) {
        files.put(e.getKey(), e.getValue().filename());
      }
    } else if (!formFields.isEmpty()) {
      bytes = encodeForm(formFields);
      putHeaderIfAbsentIgnoreCase(hdrs, "Content-Type", FORM_CONTENT_TYPE);
    } else if (bodyFile != null) {
      try {
        bytes = Files.readAllBytes(bodyFile);
      } catch (IOException e) {
        throw new HttpConnectionException("failed to read body file " + bodyFile, false, e);
      }
      if (bodyContentType != null) {
        putHeaderIfAbsentIgnoreCase(hdrs, "Content-Type", bodyContentType);
      }
    } else if (rawBody != null) {
      bytes = rawBody;
      if (bodyContentType != null) {
        putHeaderIfAbsentIgnoreCase(hdrs, "Content-Type", bodyContentType);
      }
    } else {
      bytes = new byte[0];
    }

    applyCookies(hdrs, fullUrl);

    TraceContext trace = Tracer.currentContext();
    if (trace != null && !hasHeaderIgnoreCase(hdrs, "traceparent")) {
      hdrs.put("traceparent", trace.toTraceparent());
    }
    return new PreparedPayload(hdrs, bytes, files);
  }

  private void applyCookies(Map<String, String> hdrs, String fullUrl) {
    if (cookies.isEmpty()) {
      return;
    }
    String host;
    try {
      String rawHost = URI.create(fullUrl).getHost();
      host = rawHost == null ? null : rawHost.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException e) {
      host = null;
    }
    StringBuilder sb = new StringBuilder();
    for (RequestCookie cookie : cookies) {
      if (domainMatches(host, cookie.domain())) {
        if (!sb.isEmpty()) {
          sb.append("; ");
        }
        sb.append(cookie.name()).append('=').append(cookie.value());
      }
    }
    if (sb.isEmpty()) {
      return;
    }
    String existing = findHeaderIgnoreCase(hdrs, "Cookie");
    removeHeaderInPlace(hdrs, "Cookie");
    if (existing != null && !existing.isBlank()) {
      hdrs.put("Cookie", existing + "; " + sb);
    } else {
      hdrs.put("Cookie", sb.toString());
    }
  }

  private static <K, V> Map<K, V> copyOrdered(Map<K, V> source) {
    if (source.isEmpty()) {
      return Map.of();
    }
    return Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }

  private static String normalizeDomain(String domain) {
    String trimmed = domain.strip().toLowerCase(Locale.ROOT);
    while (trimmed.startsWith(".")) {
      trimmed = trimmed.substring(1);
    }
    return trimmed;
  }

  private static boolean domainMatches(@Nullable String host, String domain) {
    if (domain.isEmpty()) {
      return true;
    }
    if (host == null) {
      return false;
    }
    return host.equals(domain) || host.endsWith("." + domain);
  }

  private static boolean hasHeaderIgnoreCase(Map<String, String> hdrs, String name) {
    return findHeaderIgnoreCase(hdrs, name) != null;
  }

  private static @Nullable String findHeaderIgnoreCase(Map<String, String> hdrs, String name) {
    for (Map.Entry<String, String> e : hdrs.entrySet()) {
      if (e.getKey().equalsIgnoreCase(name)) {
        return e.getValue();
      }
    }
    return null;
  }

  private static void putHeaderIfAbsentIgnoreCase(
      Map<String, String> hdrs, String name, String value) {
    if (!hasHeaderIgnoreCase(hdrs, name)) {
      hdrs.put(name, value);
    }
  }

  private static void removeHeaderInPlace(Map<String, String> hdrs, String name) {
    hdrs.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
  }

  private static Map<String, String> putHeaderIgnoreCase(
      Map<String, String> source, String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(source);
    removeHeaderInPlace(next, name);
    next.put(name, value);
    return next;
  }

  private static Map<String, String> removeHeaderIgnoreCase(
      Map<String, String> source, String name) {
    Map<String, String> next = new LinkedHashMap<>(source);
    removeHeaderInPlace(next, name);
    return next;
  }

  private static Map<String, String> removeContentTypeIfEquals(
      Map<String, String> source, String contentType) {
    String existing = findHeaderIgnoreCase(source, "Content-Type");
    if (existing != null && existing.equalsIgnoreCase(contentType)) {
      return removeHeaderIgnoreCase(source, "Content-Type");
    }
    return source;
  }

  private boolean shouldRetry(Throwable error, int attempt) {
    return retryWhen == null || retryWhen.test(error, attempt);
  }

  private @Nullable Duration computeRetryWait(
      int attempt,
      @Nullable ClientResponse response,
      InstantSource clock,
      @Nullable Instant deadline) {
    Duration wait = Duration.ZERO;
    if (!retryDelays.isEmpty()) {
      int idx = Math.min(attempt - 1, retryDelays.size() - 1);
      wait = retryDelays.get(idx);
    }
    if (response != null && (response.status() == 429 || response.status() == 503)) {
      Duration retryAfter = parseRetryAfter(response.header("Retry-After"), clock);
      if (retryAfter != null && retryAfter.compareTo(wait) > 0) {
        wait = retryAfter;
      }
    }
    if (deadline != null) {
      Duration remaining = Duration.between(clock.instant(), deadline);
      if (remaining.isNegative() || wait.compareTo(remaining) > 0) {
        return null;
      }
    } else if (!timeout.isZero() && !timeout.isNegative() && wait.compareTo(timeout) > 0) {
      return null;
    }
    return wait;
  }

  private static @Nullable Duration parseRetryAfter(
      @Nullable String header, InstantSource clock) {
    if (header == null || header.isBlank()) {
      return null;
    }
    String trimmed = header.strip();
    try {
      long secs = Long.parseLong(trimmed);
      return Duration.ofSeconds(Math.max(0L, secs));
    } catch (NumberFormatException ignored) {
      try {
        Instant target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant();
        Duration diff = Duration.between(clock.instant(), target);
        return diff.isNegative() ? Duration.ZERO : diff;
      } catch (RuntimeException e) {
        return null;
      }
    }
  }

  private static void sleepIfReal(HttpClientService service, Duration wait) {
    if (service.fake() != null || wait.isZero() || wait.isNegative()) {
      return;
    }
    try {
      Thread.sleep(wait);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HttpConnectionException("interrupted while waiting to retry HTTP request", false, e);
    }
  }

  private String resolveUrl(String rawUrl) {
    String substituted = substituteParams(rawUrl);
    String resolved;
    if (baseUrl != null
        && !substituted.startsWith("http://")
        && !substituted.startsWith("https://")) {
      String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
      String path = substituted.startsWith("/") ? substituted : "/" + substituted;
      resolved = base + path;
    } else {
      resolved = substituted;
    }
    if (queryParams.isEmpty()) {
      return resolved;
    }
    StringBuilder sb = new StringBuilder(resolved);
    boolean hasQuery = resolved.indexOf('?') >= 0;
    for (Map.Entry<String, String> e : queryParams.entrySet()) {
      sb.append(hasQuery ? '&' : '?')
          .append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
      hasQuery = true;
    }
    return sb.toString();
  }

  private String substituteParams(String template) {
    if (urlParams.isEmpty() || template.indexOf('{') < 0) {
      return template;
    }
    StringBuilder sb = new StringBuilder(template.length() + 16);
    int i = 0;
    while (i < template.length()) {
      int open = template.indexOf('{', i);
      if (open < 0) {
        sb.append(template, i, template.length());
        break;
      }
      int close = template.indexOf('}', open + 1);
      if (close < 0) {
        sb.append(template, i, template.length());
        break;
      }
      sb.append(template, i, open);
      String token = template.substring(open + 1, close);
      boolean raw = token.startsWith("+");
      String name = raw ? token.substring(1) : token;
      String val = urlParams.get(name);
      if (val == null) {
        sb.append(template, open, close + 1);
      } else {
        sb.append(raw ? val : encodePathSegment(val));
      }
      i = close + 1;
    }
    return sb.toString();
  }

  private static String encodePathSegment(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static byte[] encodeForm(Map<String, String> fields) {
    StringBuilder sb = new StringBuilder();
    boolean first = true;
    for (Map.Entry<String, String> e : fields.entrySet()) {
      if (!first) {
        sb.append('&');
      }
      sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
      first = false;
    }
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static Headers toHeaders(HttpResponse<?> response) {
    Map<String, List<String>> map = response.headers().map();
    HeadersBuilder hb = Headers.builder(map.size());
    for (Map.Entry<String, List<String>> e : map.entrySet()) {
      if (e.getKey().startsWith(":")) {
        continue;
      }
      for (String v : e.getValue()) {
        hb.add(e.getKey(), v);
      }
    }
    return hb.build();
  }

  /// Strips userinfo and query string (and path when `redactPath` is true) so secrets never reach
  /// logs or error messages.
  static String sanitizeForLog(String url, boolean redactPath) {
    try {
      URI u = URI.create(url);
      String scheme = u.getScheme() == null ? "http" : u.getScheme();
      String host = u.getHost() == null ? "" : u.getHost();
      int port = u.getPort();
      String base = scheme + "://" + host + (port >= 0 ? ":" + port : "");
      if (redactPath) {
        return base;
      }
      String path = u.getRawPath();
      return path == null ? base : base + path;
    } catch (IllegalArgumentException e) {
      return "<invalid-url>";
    }
  }
}
