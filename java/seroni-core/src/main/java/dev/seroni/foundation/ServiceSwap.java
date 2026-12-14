package dev.seroni.foundation;

/// Restores a swapped service binding on an [Application] when closed (for tests).
public final class ServiceSwap implements AutoCloseable {

  private final Runnable restore;
  private boolean closed;

  ServiceSwap(Runnable restore) {
    this.restore = restore;
  }

  @Override
  public void close() {
    if (!closed) {
      closed = true;
      restore.run();
    }
  }
}
