package dev.tarva.httpclient;

import dev.tarva.http.Method;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Mutable view of a request passed to `beforeSending` hooks right before each attempt is sent.
public final class OutgoingRequest {

  private final Method method;
  private final String url;
  private final Map<String, String> headers;
  private final byte[] body;
  private final @Nullable Path bodyFile;

  OutgoingRequest(
      Method method,
      String url,
      Map<String, String> headers,
      byte[] body,
      @Nullable Path bodyFile) {
    this.method = method;
    this.url = url;
    this.headers = new LinkedHashMap<>(headers);
    this.body = body;
    this.bodyFile = bodyFile;
  }

  public Method method() {
    return method;
  }

  public String url() {
    return url;
  }

  public Map<String, String> headers() {
    return headers;
  }

  public @Nullable String header(String name) {
    for (Map.Entry<String, String> e : headers.entrySet()) {
      if (e.getKey().equalsIgnoreCase(name)) {
        return e.getValue();
      }
    }
    return null;
  }

  public void setHeader(String name, String value) {
    headers.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
    headers.put(name, value);
  }

  /// The body. That of a `bodyFile` request is read from disk by this call, all at once.
  public byte[] body() {
    if (bodyFile == null) {
      return body;
    }
    try {
      return Files.readAllBytes(bodyFile);
    } catch (IOException e) {
      throw new HttpConnectionException("failed to read body file " + bodyFile, false, e);
    }
  }

  /// The body for the network; a file is sent from disk, a part at a time.
  HttpRequest.BodyPublisher publisher() {
    if (bodyFile == null) {
      return body.length == 0
          ? HttpRequest.BodyPublishers.noBody()
          : HttpRequest.BodyPublishers.ofByteArray(body);
    }
    try {
      return HttpRequest.BodyPublishers.ofFile(bodyFile);
    } catch (IOException e) {
      throw new HttpConnectionException("failed to read body file " + bodyFile, false, e);
    }
  }

  /// This body in a request to `nextUrl`, for a redirect.
  OutgoingRequest redirected(Method nextMethod, String nextUrl, Map<String, String> nextHeaders) {
    return new OutgoingRequest(nextMethod, nextUrl, nextHeaders, body, bodyFile);
  }
}
