package io.belac.larajava.httpclient;

import io.belac.larajava.http.Headers;
import io.belac.larajava.http.HeadersBuilder;
import io.belac.larajava.http.Method;
import io.belac.larajava.json.Json;
import io.belac.larajava.telemetry.TraceContext;
import io.belac.larajava.telemetry.Tracer;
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
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
  private static final String DEFAULT_USER_AGENT = "Larajava/0.1";

  private final @Nullable String baseUrl;
  private final Map<String, String> urlParams;
  private final Map<String, String> queryParams;
  private final Map<String, String> headers;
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
  private final boolean ensureSuccessful;
  private final boolean redactUrl;
  private final List<Consumer<OutgoingRequest>> beforeHooks;
  private final List<Consumer<ClientResponse>> afterHooks;

  private PendingRequest(
      @Nullable String baseUrl,
      Map<String, String> urlParams,
      Map<String, String> queryParams,
      Map<String, String> headers,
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
      boolean ensureSuccessful,
      boolean redactUrl,
      List<Consumer<OutgoingRequest>> beforeHooks,
      List<Consumer<ClientResponse>> afterHooks) {
    this.baseUrl = baseUrl;
    this.urlParams = Map.copyOf(urlParams);
    this.queryParams = Map.copyOf(queryParams);
    this.headers = Map.copyOf(headers);
    this.formFields = Map.copyOf(formFields);
    this.attachments = Map.copyOf(attachments);
    this.rawBody = rawBody;
    this.bodyFile = bodyFile;
    this.bodyContentType = bodyContentType;
    this.timeout = timeout;
    this.connectTimeout = connectTimeout;
    this.totalTimeout = totalTimeout;
    this.maxAttempts = maxAttempts;
    this.retryDelays = List.copyOf(retryDelays);
    this.retryWhen = retryWhen;
    this.ensureSuccessful = ensureSuccessful;
    this.redactUrl = redactUrl;
    this.beforeHooks = List.copyOf(beforeHooks);
    this.afterHooks = List.copyOf(afterHooks);
  }

  static PendingRequest defaults() {
    return new PendingRequest(
        null, Map.of(), Map.of(), Map.of("User-Agent", DEFAULT_USER_AGENT),
        Map.of(), Map.of(), null, null, null,
        DEFAULT_TIMEOUT, DEFAULT_CONNECT_TIMEOUT, null,
        1, List.of(), null, false, false, List.of(), List.of());
  }

  public PendingRequest baseUrl(String url) {
    return new PendingRequest(
        url, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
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
        baseUrl, next, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest query(String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(queryParams);
    next.put(name, value);
    return new PendingRequest(
        baseUrl, urlParams, next, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest query(Map<String, String> params) {
    Map<String, String> next = new LinkedHashMap<>(queryParams);
    next.putAll(params);
    return new PendingRequest(
        baseUrl, urlParams, next, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest header(String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(headers);
    next.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
    next.put(name, value);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, next, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest headers(Map<String, String> map) {
    PendingRequest current = this;
    for (Map.Entry<String, String> e : map.entrySet()) {
      current = current.header(e.getKey(), e.getValue());
    }
    return current;
  }

  public PendingRequest accept(String contentType) {
    return header("Accept", contentType);
  }

  public PendingRequest acceptJson() {
    return accept("application/json");
  }

  public PendingRequest token(String bearerToken) {
    return header("Authorization", "Bearer " + bearerToken);
  }

  public PendingRequest basicAuth(String username, String password) {
    String encoded = Base64.getEncoder()
        .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    return header("Authorization", "Basic " + encoded);
  }

  public PendingRequest userAgent(String ua) {
    return header("User-Agent", ua);
  }

  public PendingRequest redactUrl() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, true, beforeHooks, afterHooks);
  }

  public PendingRequest json(Object payload) {
    return body(Json.bytes(payload), "application/json");
  }

  public PendingRequest form(Map<String, String> fields) {
    Map<String, String> next = new LinkedHashMap<>(formFields);
    next.putAll(fields);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, next, attachments, null, null,
        "application/x-www-form-urlencoded", timeout, connectTimeout, totalTimeout, maxAttempts,
        retryDelays, retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest attach(String field, Attachment attachment) {
    Map<String, Attachment> next = new LinkedHashMap<>(attachments);
    next.put(field, attachment);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, next, null, null, null,
        timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest body(byte[] content, String contentType) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, Map.of(), Map.of(), content, null, contentType,
        timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest bodyFile(Path path, String contentType) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, Map.of(), Map.of(), null, path, contentType,
        timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest timeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, duration, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest connectTimeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, duration, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest totalTimeout(Duration duration) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, duration, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest retry(int attempts, Duration... waits) {
    if (attempts < 1) {
      throw new IllegalArgumentException("retry attempts must be at least 1");
    }
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, attempts, List.of(waits),
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest retryWhen(BiPredicate<Throwable, Integer> predicate) {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        predicate, ensureSuccessful, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest ensureSuccessful() {
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, true, redactUrl, beforeHooks, afterHooks);
  }

  public PendingRequest beforeSending(Consumer<OutgoingRequest> hook) {
    List<Consumer<OutgoingRequest>> next = new ArrayList<>(beforeHooks.size() + 1);
    next.addAll(beforeHooks);
    next.add(hook);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, next, afterHooks);
  }

  public PendingRequest afterResponse(Consumer<ClientResponse> hook) {
    List<Consumer<ClientResponse>> next = new ArrayList<>(afterHooks.size() + 1);
    next.addAll(afterHooks);
    next.add(hook);
    return new PendingRequest(
        baseUrl, urlParams, queryParams, headers, formFields, attachments, rawBody, bodyFile,
        bodyContentType, timeout, connectTimeout, totalTimeout, maxAttempts, retryDelays,
        retryWhen, ensureSuccessful, redactUrl, beforeHooks, next);
  }

  // ---- Execution -------------------------------------------------------------------------

  public ClientResponse get(String url) {
    return send(Method.GET, url);
  }

  public ClientResponse post(String url) {
    return send(Method.POST, url);
  }

  public ClientResponse put(String url) {
    return send(Method.PUT, url);
  }

  public ClientResponse patch(String url) {
    return send(Method.PATCH, url);
  }

  public ClientResponse delete(String url) {
    return send(Method.DELETE, url);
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

  public ClientResponse send(Method method, String url) {
    HttpClientService service = HttpClientService.KEY.get();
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
          if (ensureSuccessful || maxAttempts > 1) {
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
    PreparedPayload payload = preparePayload();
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
      HttpResponse<InputStream> res = service.jdkClient(connectTimeout)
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

  private ClientResponse executeOnce(
      HttpClientService service, Method method, String fullUrl, String safeUrl) {
    PreparedPayload payload = preparePayload();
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
        return new ClientResponse(faked.status(), faked.headers(), faked.body(), safeUrl);
      }
    }

    HttpRequest jdkReq = toJdkRequest(outgoing);
    try {
      HttpResponse<byte[]> res = service.jdkClient(connectTimeout)
          .send(jdkReq, HttpResponse.BodyHandlers.ofByteArray());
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

  private PreparedPayload preparePayload() {
    Map<String, String> hdrs = new LinkedHashMap<>(headers);
    Map<String, String> files = new LinkedHashMap<>();
    byte[] bytes;
    if (!attachments.isEmpty()) {
      String boundary = "----LarajavaBoundary" + UUID.randomUUID().toString().replace("-", "");
      bytes = MultipartEncoder.encode(boundary, formFields, attachments);
      hdrs.put("Content-Type", "multipart/form-data; boundary=" + boundary);
      for (Map.Entry<String, Attachment> e : attachments.entrySet()) {
        files.put(e.getKey(), e.getValue().filename());
      }
    } else if (!formFields.isEmpty()) {
      bytes = encodeForm(formFields);
      hdrs.putIfAbsent("Content-Type", "application/x-www-form-urlencoded");
    } else if (bodyFile != null) {
      try {
        bytes = Files.readAllBytes(bodyFile);
      } catch (IOException e) {
        throw new HttpConnectionException("failed to read body file " + bodyFile, false, e);
      }
      if (bodyContentType != null) {
        hdrs.putIfAbsent("Content-Type", bodyContentType);
      }
    } else if (rawBody != null) {
      bytes = rawBody;
      if (bodyContentType != null) {
        hdrs.putIfAbsent("Content-Type", bodyContentType);
      }
    } else {
      bytes = new byte[0];
    }
    TraceContext trace = Tracer.currentContext();
    if (trace != null && !hdrs.containsKey("traceparent") && !hdrs.containsKey("Traceparent")) {
      hdrs.put("traceparent", trace.toTraceparent());
    }
    return new PreparedPayload(hdrs, bytes, files);
  }

  private boolean shouldRetry(Throwable error, int attempt) {
    return retryWhen == null || retryWhen.test(error, attempt);
  }

  private @Nullable Duration computeRetryWait(
      int attempt,
      @Nullable ClientResponse response,
      java.time.InstantSource clock,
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
      @Nullable String header, java.time.InstantSource clock) {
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
