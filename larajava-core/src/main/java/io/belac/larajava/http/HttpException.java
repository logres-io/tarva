package io.belac.larajava.http;

import java.util.List;

/// Ends a request with a given status. The message is shown to the client, so keep it free of
/// internals. Thrown anywhere in a handler or middleware; the error renderer turns it into a
/// response.
public class HttpException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final int status;
  private final transient List<Header> headers;

  public HttpException(int status, String message) {
    this(status, message, List.of());
  }

  public HttpException(int status, String message, List<Header> headers) {
    super(message, null, false, false);
    if (status < 400 || status > 599) {
      throw new IllegalArgumentException("an HTTP error status is 400-599, not " + status);
    }
    this.status = status;
    this.headers = List.copyOf(headers);
  }

  public static HttpException badRequest(String message) {
    return new HttpException(400, message);
  }

  public static HttpException unauthorized() {
    return new HttpException(401, "Unauthenticated.");
  }

  public static HttpException forbidden() {
    return new HttpException(403, "This action is unauthorized.");
  }

  public static HttpException notFound() {
    return new HttpException(404, "Not Found");
  }

  public static HttpException payloadTooLarge() {
    return new HttpException(413, "Payload Too Large");
  }

  /// Throws an [HttpException] when `condition` is true (matching Laravel's `abort_if`).
  public static void abortIf(boolean condition, int status, String message) {
    if (condition) {
      throw new HttpException(status, message);
    }
  }

  /// Throws an [HttpException] when `condition` is false (matching Laravel's `abort_unless`).
  public static void abortUnless(boolean condition, int status, String message) {
    if (!condition) {
      throw new HttpException(status, message);
    }
  }

  /// A copy of this exception carrying an additional response header (for example `Retry-After`).
  public HttpException withHeader(String name, String value) {
    java.util.ArrayList<Header> next = new java.util.ArrayList<>(headers.size() + 1);
    next.addAll(headers);
    next.add(new Header(name, value));
    return new HttpException(status, getMessage() == null ? "" : getMessage(), next);
  }

  public int status() {
    return status;
  }

  public List<Header> headers() {
    return headers;
  }
}
