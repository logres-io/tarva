package dev.seroni.database;

import dev.seroni.http.HttpException;

/// Thrown when an optimistic-locking check (`@Version`) detects that a row was modified
/// concurrently by another transaction or request. Renders `409 Conflict` when unhandled in an
/// HTTP handler.
public final class OptimisticLockException extends HttpException {

  private static final long serialVersionUID = 1L;

  private final Class<?> modelType;
  private final Object key;
  private final long expectedVersion;

  public OptimisticLockException(Class<?> modelType, Object key, long expectedVersion) {
    super(
        409,
        modelType.getSimpleName()
            + " ["
            + key
            + "] was modified concurrently (expected version "
            + expectedVersion
            + ")");
    this.modelType = modelType;
    this.key = key;
    this.expectedVersion = expectedVersion;
  }

  /// The model record class whose row conflicted.
  public Class<?> modelType() {
    return modelType;
  }

  /// The primary key of the conflicting row.
  public Object key() {
    return key;
  }

  /// The stale version the writer expected to match.
  public long expectedVersion() {
    return expectedVersion;
  }
}
