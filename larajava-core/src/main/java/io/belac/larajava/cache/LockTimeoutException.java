package io.belac.larajava.cache;

import io.belac.larajava.http.HttpException;

/// Thrown when a blocking [CacheLock] cannot be acquired before its wait duration expires.
/// Renders as HTTP `423 Locked` when uncaught in a handler.
public final class LockTimeoutException extends HttpException {

  private static final long serialVersionUID = 1L;

  private final String lockName;

  public LockTimeoutException(String lockName) {
    super(423, "Locked");
    this.lockName = lockName;
  }

  public String lockName() {
    return lockName;
  }
}
