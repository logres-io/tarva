package dev.tarva.queue;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory asynchronous [QueueDriver] supporting delayed jobs, visibility-timeout
/// reclamation, retries/releases, and failed-job management.
public final class MemoryQueueDriver implements QueueDriver {

  private final InstantSource clock;
  private final AtomicLong nextId = new AtomicLong();
  private final Object monitor = new Object();
  private final Map<String, List<MemoryQueueEntry>> queues = new LinkedHashMap<>();
  private final Deque<FailedJob> failed = new ArrayDeque<>();

  public MemoryQueueDriver(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public String driverName() {
    return "memory";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    String id = Long.toString(nextId.incrementAndGet());
    Instant now = clock.instant();
    MemoryQueueEntry entry =
        new MemoryQueueEntry(id, queue, jobName, payloadJson, now, availableAt, retryUntil);
    synchronized (monitor) {
      queues.computeIfAbsent(queue, k -> new ArrayList<>()).add(entry);
    }
    return id;
  }

  @Override
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    Instant now = clock.instant();
    Instant staleThreshold = now.minus(retryAfter);
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(queue);
      if (list == null || list.isEmpty()) {
        return null;
      }
      for (MemoryQueueEntry entry : list) {
        if (entry.availableAt.isAfter(now)) {
          continue;
        }
        if (entry.reservedAt == null || !entry.reservedAt.isAfter(staleThreshold)) {
          entry.attempts++;
          entry.reservedAt = now;
          return entry.snapshot();
        }
      }
      return null;
    }
  }

  @Override
  public void delete(QueuedJob job) {
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(job.queue());
      if (list != null) {
        list.removeIf(e -> e.id.equals(job.id()));
      }
    }
  }

  @Override
  public void release(QueuedJob job, Duration delay, int exceptions) {
    Instant availableAt = clock.instant().plus(delay);
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(job.queue());
      if (list == null) {
        return;
      }
      for (MemoryQueueEntry entry : list) {
        if (entry.id.equals(job.id())) {
          entry.reservedAt = null;
          entry.availableAt = availableAt;
          entry.exceptions = exceptions;
          return;
        }
      }
    }
  }

  @Override
  public void fail(QueuedJob job, Throwable error) {
    Instant now = clock.instant();
    FailedJob record = new FailedJob(
        UUID.randomUUID().toString(),
        driverName(),
        job.queue(),
        job.name(),
        job.payloadJson(),
        FailedJob.formatException(error),
        now);
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(job.queue());
      if (list != null) {
        list.removeIf(e -> e.id.equals(job.id()));
      }
      failed.addFirst(record);
    }
  }

  @Override
  public void recordFailed(FailedJob job) {
    synchronized (monitor) {
      failed.addFirst(job);
    }
  }

  @Override
  public long size(String queue) {
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(queue);
      return list == null ? 0L : list.size();
    }
  }

  @Override
  public void clear(String queue) {
    synchronized (monitor) {
      List<MemoryQueueEntry> list = queues.get(queue);
      if (list != null) {
        list.clear();
      }
    }
  }

  @Override
  public List<FailedJob> failedJobs() {
    synchronized (monitor) {
      return List.copyOf(failed);
    }
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    synchronized (monitor) {
      for (FailedJob job : failed) {
        if (job.uuid().equals(uuid)) {
          return job;
        }
      }
      return null;
    }
  }

  @Override
  public boolean retryFailed(String uuid) {
    FailedJob found = null;
    synchronized (monitor) {
      Iterator<FailedJob> it = failed.iterator();
      while (it.hasNext()) {
        FailedJob job = it.next();
        if (job.uuid().equals(uuid)) {
          found = job;
          it.remove();
          break;
        }
      }
    }
    if (found == null) {
      return false;
    }
    push(found.queue(), found.name(), found.payloadJson(), clock.instant(), null);
    return true;
  }

  @Override
  public boolean forgetFailed(String uuid) {
    synchronized (monitor) {
      return failed.removeIf(j -> j.uuid().equals(uuid));
    }
  }

  @Override
  public long flushFailed() {
    synchronized (monitor) {
      long count = failed.size();
      failed.clear();
      return count;
    }
  }
}
