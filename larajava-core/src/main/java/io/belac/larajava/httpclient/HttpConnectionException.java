package io.belac.larajava.httpclient;

/// Thrown when an outbound HTTP request fails to connect, fails TLS, or times out.
public final class HttpConnectionException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final boolean timeout;

  public HttpConnectionException(String message, boolean timeout, Throwable cause) {
    super(message, cause);
    this.timeout = timeout;
  }

  public HttpConnectionException(String message, boolean timeout) {
    super(message);
    this.timeout = timeout;
  }

  public boolean isTimeout() {
    return timeout;
  }
}
