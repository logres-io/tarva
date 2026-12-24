package dev.tarva.queue;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/// In-process lifecycle callbacks registered on a dispatched [Batch].
final class BatchCallbacks {

  private final List<Consumer<Batch>> thenCallbacks;
  private final List<BiConsumer<Batch, Throwable>> failureCallbacks;
  private final List<Consumer<Batch>> finallyCallbacks;
  private final List<Consumer<Batch>> progressCallbacks;
  private final AtomicBoolean finalized = new AtomicBoolean();

  BatchCallbacks(
      List<Consumer<Batch>> thenCallbacks,
      List<BiConsumer<Batch, Throwable>> failureCallbacks,
      List<Consumer<Batch>> finallyCallbacks,
      List<Consumer<Batch>> progressCallbacks) {
    this.thenCallbacks = List.copyOf(thenCallbacks);
    this.failureCallbacks = List.copyOf(failureCallbacks);
    this.finallyCallbacks = List.copyOf(finallyCallbacks);
    this.progressCallbacks = List.copyOf(progressCallbacks);
  }

  boolean isEmpty() {
    return thenCallbacks.isEmpty()
        && failureCallbacks.isEmpty()
        && finallyCallbacks.isEmpty()
        && progressCallbacks.isEmpty();
  }

  void fireProgress(Batch batch) {
    for (Consumer<Batch> cb : progressCallbacks) {
      cb.accept(batch);
    }
  }

  void fireFailure(Batch batch, Throwable error) {
    for (BiConsumer<Batch, Throwable> cb : failureCallbacks) {
      cb.accept(batch, error);
    }
  }

  void fireFinishedIfFirst(Batch batch) {
    if (!batch.finished() || !finalized.compareAndSet(false, true)) {
      return;
    }
    if (!batch.hasFailures() && !batch.cancelled()) {
      for (Consumer<Batch> cb : thenCallbacks) {
        cb.accept(batch);
      }
    }
    for (Consumer<Batch> cb : finallyCallbacks) {
      cb.accept(batch);
    }
  }
}
