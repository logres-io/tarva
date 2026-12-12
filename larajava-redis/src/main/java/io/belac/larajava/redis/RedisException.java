package io.belac.larajava.redis;

/// Runtime exception raised when a Redis command, connection, or protocol decode fails.
public final class RedisException extends RuntimeException {

  public RedisException(String message) {
    super(message);
  }

  public RedisException(String message, Throwable cause) {
    super(message, cause);
  }
}
