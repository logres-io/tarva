package io.belac.larajava.httpclient;

/// Thrown in tests when `HttpFake.preventStrayRequests()` is enabled or a sequence is exhausted
/// and an outbound request has no matching fake answer.
public final class StrayRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public StrayRequestException(String message) {
    super(message);
  }
}
