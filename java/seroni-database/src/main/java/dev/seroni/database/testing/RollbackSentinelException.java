package dev.seroni.database.testing;

/// Internal sentinel thrown at the end of a [DatabaseTransactions] block to trigger rollback
/// without allocating a stack trace.
final class RollbackSentinelException extends RuntimeException {

  static final RollbackSentinelException INSTANCE = new RollbackSentinelException();

  private RollbackSentinelException() {
    super(null, null, false, false);
  }
}
