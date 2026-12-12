package io.belac.larajava.httpclient;

/// Thrown when an outbound HTTP response body cannot be decoded as JSON into the requested type.
public final class HttpDecodeException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public HttpDecodeException(String message, Throwable cause) {
    super(message, cause);
  }
}
