package io.belac.larajava.foundation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Concurrency for handlers, like Laravel Go's `task` package.
///
/// - [#all] runs I/O tasks side by side on virtual threads and fails fast.
/// - [#compute] runs one CPU-heavy task on the platform CPU pool.
/// - [#background] runs work after the response, on a virtual thread.
///
/// Every task sees the same application and services as its caller.
public final class Tasks {

  private static final Logger LOG = LoggerFactory.getLogger(Tasks.class);

  private Tasks() {}

  /// Runs tasks at once, each on its own virtual thread, and returns their results in order.
  /// When one fails, the others are interrupted and the first failure is thrown. Use it to
  /// overlap waits, such as several HTTP or database calls.
  @SafeVarargs
  @SuppressWarnings("varargs")
  public static <T> List<T> all(Callable<? extends T>... tasks) throws Exception {
    return all(Arrays.asList(tasks));
  }

  /// [#all(Callable[])] for a list.
  public static <T> List<T> all(List<? extends Callable<? extends T>> tasks) throws Exception {
    ScopeSnapshot scope = ScopeSnapshot.capture(true);
    int n = tasks.size();
    List<Future<T>> futures = new ArrayList<>(n);
    Map<Future<T>, Integer> index = new HashMap<>(n * 2);
    Object[] results = new Object[n];
    try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
      CompletionService<T> done = new ExecutorCompletionService<>(exec);
      for (int i = 0; i < n; i++) {
        Callable<? extends T> task = tasks.get(i);
        Future<T> f = done.submit(() -> scope.call(task));
        futures.add(f);
        index.put(f, i);
      }
      for (int i = 0; i < n; i++) {
        Future<T> f = done.take();
        try {
          results[index.get(f)] = f.get();
        } catch (ExecutionException e) {
          for (Future<T> other : futures) {
            other.cancel(true);
          }
          throw unwrap(e);
        }
      }
    } catch (InterruptedException e) {
      for (Future<T> f : futures) {
        f.cancel(true);
      }
      Thread.currentThread().interrupt();
      throw e;
    }
    List<T> out = new ArrayList<>(n);
    for (Object r : results) {
      @SuppressWarnings("unchecked")
      T t = (T) r;
      out.add(t);
    }
    return out;
  }

  /// Runs a CPU-heavy computation on the platform CPU pool and waits for it. Only for work that
  /// computes for a long time without blocking; anything that waits belongs on a virtual thread.
  public static <T> T compute(Callable<T> work) throws Exception {
    ScopeSnapshot scope = ScopeSnapshot.capture(true);
    return Current.app().threads().compute(() -> scope.call(work));
  }

  /// Runs work after the caller moves on, on a virtual thread, with the application and services
  /// but not the request, so the request's body can be freed. A failure is logged.
  public static void background(Runnable work) {
    ScopeSnapshot scope = ScopeSnapshot.capture(false);
    Application app = Current.app();
    String requestId = Current.requestId();
    app.threads()
        .io()
        .execute(
            () -> {
              try {
                scope.call(
                    () -> {
                      work.run();
                      return null;
                    });
              } catch (Exception e) {
                LOG.atError()
                    .setMessage("background task failed")
                    .addKeyValue("request_id", requestId)
                    .setCause(e)
                    .log();
              }
            });
  }

  private static Exception unwrap(ExecutionException e) {
    Throwable cause = e.getCause();
    if (cause instanceof Exception ex) {
      return ex;
    }
    if (cause instanceof Error err) {
      throw err;
    }
    return e;
  }
}
