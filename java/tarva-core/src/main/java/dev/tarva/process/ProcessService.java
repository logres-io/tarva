package dev.tarva.process;

import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import org.jspecify.annotations.Nullable;

/// Application process-runner service holding the per-application [ProcessFake] slot.
public final class ProcessService {

  public static final ServiceKey<ProcessService> KEY = ServiceKey.create("process");

  private final Object lock = new Object();
  private volatile @Nullable ProcessFake fake;

  public ProcessService() {}

  public static ProcessService boot(BootContext ctx) {
    return new ProcessService();
  }

  @Nullable ProcessFake fake() {
    return fake;
  }

  void installFake(ProcessFake newFake) {
    synchronized (lock) {
      if (this.fake != null) {
        throw new IllegalStateException("a ProcessFake is already installed on this application");
      }
      this.fake = newFake;
    }
  }

  void replaceFake(@Nullable ProcessFake newFake) {
    synchronized (lock) {
      this.fake = newFake;
    }
  }
}
