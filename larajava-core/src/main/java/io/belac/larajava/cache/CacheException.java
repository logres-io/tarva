package io.belac.larajava.cache;

/// Thrown when a cache backend operation or value decode fails.
public final class CacheException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public CacheException(String message) {
    super(message);
  }

  public CacheException(String message, Throwable cause) {
    super(message, cause);
  }
}
