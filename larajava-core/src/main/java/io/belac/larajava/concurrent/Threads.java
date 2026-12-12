package io.belac.larajava.concurrent;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/// Every thread the application owns, in one place. See `docs/threads-and-memory.md`.
///
/// - **I/O** runs on virtual threads: requests, database calls, HTTP calls, file access, waits.
/// - **CPU** work runs on a small pool of platform threads, at most one per core, that shrinks
///   to nothing when idle. Use it only for work that computes for a long time without blocking:
///   hashing passwords, resizing images, compressing large payloads.
/// - **Timers** run on one scheduler whose worker is a virtual thread.
///
/// Libraries get their threads from here too. A connection pool such as HikariCP is handed
/// [#virtual(String)] as its thread factory and [#scheduler()] for housekeeping, so it never
/// starts platform threads of its own.
public final class Threads implements AutoCloseable {

  private final ExecutorService io;
  private final ThreadPoolExecutor cpu;
  private final ScheduledThreadPoolExecutor scheduler;

  private Threads(int cpuThreads) {
    if (cpuThreads < 1) {
      throw new IllegalArgumentException("at least one CPU thread is needed, not " + cpuThreads);
    }
    // Unnamed on purpose: a name would cost a string per thread.
    this.io = Executors.newVirtualThreadPerTaskExecutor();
    this.cpu =
        new ThreadPoolExecutor(
            cpuThreads,
            cpuThreads,
            30,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            platform("cpu"));
    this.cpu.allowCoreThreadTimeOut(true);
    this.scheduler = new ScheduledThreadPoolExecutor(1, virtual("scheduler"));
    this.scheduler.setRemoveOnCancelPolicy(true);
  }

  /// Pools with this many CPU threads.
  public static Threads create(int cpuThreads) {
    return new Threads(cpuThreads);
  }

  /// Pools with one CPU thread per available core.
  public static Threads create() {
    return new Threads(Runtime.getRuntime().availableProcessors());
  }

  /// A factory for named virtual threads: `prefix-0`, `prefix-1`, …
  public static ThreadFactory virtual(String prefix) {
    return Thread.ofVirtual().name(prefix + "-", 0).factory();
  }

  private static ThreadFactory platform(String prefix) {
    AtomicInteger n = new AtomicInteger();
    return r -> {
      Thread t = new Thread(r, prefix + "-" + n.getAndIncrement());
      t.setDaemon(true);
      return t;
    };
  }

  /// One new virtual thread per task. For everything that waits.
  public ExecutorService io() {
    return io;
  }

  /// The platform pool for long computations. Prefer [#compute(Callable)].
  public ExecutorService cpu() {
    return cpu;
  }

  /// Timers and periodic work. Keep each tick short; hand longer work to [#io()].
  public ScheduledExecutorService scheduler() {
    return scheduler;
  }

  /// The most CPU threads that can run at once.
  public int cpuThreads() {
    return cpu.getMaximumPoolSize();
  }

  /// Runs a computation on the CPU pool and waits for it. The calling virtual thread parks
  /// while it waits, so its carrier is free for other work.
  public <T> T compute(Callable<T> work) throws Exception {
    Future<T> f = cpu.submit(work);
    try {
      return f.get();
    } catch (InterruptedException e) {
      f.cancel(true);
      Thread.currentThread().interrupt();
      throw e;
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof Exception ex) {
        throw ex;
      }
      if (cause instanceof Error err) {
        throw err;
      }
      throw e;
    }
  }

  /// Stops taking work and waits up to five seconds for running tasks.
  @Override
  public void close() {
    scheduler.shutdownNow();
    cpu.shutdown();
    io.shutdown();
    try {
      cpu.awaitTermination(5, TimeUnit.SECONDS);
      io.awaitTermination(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
