package io.belac.larajava.queue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory [BatchRepository] used by default in [QueueManager].
public final class MemoryBatchRepository implements BatchRepository {

  private final ConcurrentHashMap<String, Batch> batches = new ConcurrentHashMap<>();

  @Override
  public Batch create(
      String id, String name, int totalJobs, boolean allowFailures, Instant createdAt) {
    Instant finishedAt = totalJobs == 0 ? createdAt : null;
    Batch batch =
        new Batch(
            id,
            name,
            totalJobs,
            totalJobs,
            0,
            List.of(),
            allowFailures,
            false,
            createdAt,
            null,
            finishedAt);
    batches.put(id, batch);
    return batch;
  }

  @Override
  public @Nullable Batch find(String id) {
    return batches.get(id);
  }

  @Override
  public Batch recordSuccess(String id, Instant now) {
    Batch updated =
        batches.compute(
            id,
            (k, cur) -> {
              if (cur == null) {
                throw new QueueException("unknown batch id: " + id);
              }
              int nextPending = Math.max(0, cur.pendingJobs() - 1);
              Instant finished = nextPending == 0 && cur.finishedAt() == null ? now : cur.finishedAt();
              return new Batch(
                  cur.id(),
                  cur.name(),
                  cur.totalJobs(),
                  nextPending,
                  cur.failedJobs(),
                  cur.failedJobIds(),
                  cur.allowFailures(),
                  cur.cancelled(),
                  cur.createdAt(),
                  cur.cancelledAt(),
                  finished);
            });
    if (updated == null) {
      throw new QueueException("unknown batch id: " + id);
    }
    return updated;
  }

  @Override
  public Batch recordFailure(String id, String jobId, Instant now) {
    Batch updated =
        batches.compute(
            id,
            (k, cur) -> {
              if (cur == null) {
                throw new QueueException("unknown batch id: " + id);
              }
              int nextPending = Math.max(0, cur.pendingJobs() - 1);
              int nextFailed = cur.failedJobs() + 1;
              List<String> failedIds = new ArrayList<>(cur.failedJobIds().size() + 1);
              failedIds.addAll(cur.failedJobIds());
              failedIds.add(jobId);
              boolean nowCancelled = cur.cancelled() || !cur.allowFailures();
              Instant cancelledAt =
                  nowCancelled && cur.cancelledAt() == null ? now : cur.cancelledAt();
              Instant finished =
                  (nextPending == 0 || !cur.allowFailures()) && cur.finishedAt() == null
                      ? now
                      : cur.finishedAt();
              return new Batch(
                  cur.id(),
                  cur.name(),
                  cur.totalJobs(),
                  nextPending,
                  nextFailed,
                  failedIds,
                  cur.allowFailures(),
                  nowCancelled,
                  cur.createdAt(),
                  cancelledAt,
                  finished);
            });
    if (updated == null) {
      throw new QueueException("unknown batch id: " + id);
    }
    return updated;
  }

  @Override
  public Batch addJobs(String id, int count) {
    if (count < 0) {
      throw new IllegalArgumentException("count must be >= 0");
    }
    Batch updated =
        batches.compute(
            id,
            (k, cur) -> {
              if (cur == null) {
                throw new QueueException("unknown batch id: " + id);
              }
              return new Batch(
                  cur.id(),
                  cur.name(),
                  cur.totalJobs() + count,
                  cur.pendingJobs() + count,
                  cur.failedJobs(),
                  cur.failedJobIds(),
                  cur.allowFailures(),
                  cur.cancelled(),
                  cur.createdAt(),
                  cur.cancelledAt(),
                  null);
            });
    if (updated == null) {
      throw new QueueException("unknown batch id: " + id);
    }
    return updated;
  }

  @Override
  public Batch cancel(String id, Instant now) {
    Batch updated =
        batches.compute(
            id,
            (k, cur) -> {
              if (cur == null) {
                throw new QueueException("unknown batch id: " + id);
              }
              Instant cancelledAt = cur.cancelledAt() != null ? cur.cancelledAt() : now;
              Instant finishedAt = cur.finishedAt() != null ? cur.finishedAt() : now;
              return new Batch(
                  cur.id(),
                  cur.name(),
                  cur.totalJobs(),
                  cur.pendingJobs(),
                  cur.failedJobs(),
                  cur.failedJobIds(),
                  cur.allowFailures(),
                  true,
                  cur.createdAt(),
                  cancelledAt,
                  finishedAt);
            });
    if (updated == null) {
      throw new QueueException("unknown batch id: " + id);
    }
    return updated;
  }
}
