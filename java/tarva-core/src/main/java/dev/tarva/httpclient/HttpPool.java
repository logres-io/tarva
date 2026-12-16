package dev.tarva.httpclient;

import dev.tarva.foundation.Application;
import dev.tarva.foundation.Current;
import dev.tarva.http.Method;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;

/// Concurrent request pool passed to `Http.pool(Consumer<HttpPool>)`. Each request added via
/// [#as(String)] (or directly on the pool) runs concurrently on its own virtual thread while
/// inheriting the caller's [HttpClientService] (including [HttpFake]) and [TraceContext].
public final class HttpPool {

  private final PendingRequest base;
  private final List<PooledTask> tasks = new ArrayList<>();
  private final Set<String> keys = new HashSet<>();
  private int autoIndex;

  HttpPool(PendingRequest base) {
    this.base = base;
  }

  /// Names the next pooled request so its [ClientResponse] can be looked up by `key`.
  public PooledRequest as(String key) {
    return new PooledRequest(this, key, base);
  }

  private PooledRequest nextAuto() {
    String key;
    do {
      key = Integer.toString(autoIndex++);
    } while (keys.contains(key));
    return new PooledRequest(this, key, base);
  }

  public PooledRequest baseUrl(String url) {
    return nextAuto().baseUrl(url);
  }

  public PooledRequest withToken(String token) {
    return nextAuto().withToken(token);
  }

  public PooledRequest withToken(String token, String type) {
    return nextAuto().withToken(token, type);
  }

  public PooledRequest withHeader(String name, String value) {
    return nextAuto().withHeader(name, value);
  }

  public PooledRequest withHeaders(Map<String, String> map) {
    return nextAuto().withHeaders(map);
  }

  public PooledRequest acceptJson() {
    return nextAuto().acceptJson();
  }

  public PooledRequest asJson() {
    return nextAuto().asJson();
  }

  public PooledRequest asForm() {
    return nextAuto().asForm();
  }

  public PooledRequest asMultipart() {
    return nextAuto().asMultipart();
  }

  public PooledRequest timeout(Duration duration) {
    return nextAuto().timeout(duration);
  }

  public PooledRequest retry(int attempts, Duration... waits) {
    return nextAuto().retry(attempts, waits);
  }

  public PooledRequest withoutRedirecting() {
    return nextAuto().withoutRedirecting();
  }

  public PooledRequest withoutVerifying() {
    return nextAuto().withoutVerifying();
  }

  public void get(String url) {
    nextAuto().get(url);
  }

  public void get(String url, Map<String, String> query) {
    nextAuto().get(url, query);
  }

  public void post(String url) {
    nextAuto().post(url);
  }

  public void post(String url, Object body) {
    nextAuto().post(url, body);
  }

  public void put(String url) {
    nextAuto().put(url);
  }

  public void put(String url, Object body) {
    nextAuto().put(url, body);
  }

  public void patch(String url) {
    nextAuto().patch(url);
  }

  public void patch(String url, Object body) {
    nextAuto().patch(url, body);
  }

  public void delete(String url) {
    nextAuto().delete(url);
  }

  public void delete(String url, Object body) {
    nextAuto().delete(url, body);
  }

  public void head(String url) {
    nextAuto().head(url);
  }

  public void send(Method method, String url) {
    nextAuto().send(method, url);
  }

  void add(String key, PendingRequest request, Method method, String url) {
    if (!keys.add(key)) {
      throw new IllegalArgumentException("duplicate HttpPool request key: " + key);
    }
    tasks.add(new PooledTask(key, request, method, url));
  }

  Map<String, ClientResponse> execute() {
    if (tasks.isEmpty()) {
      return Map.of();
    }
    Application app = Current.hasApp() ? Current.app() : null;
    HttpClientService service = HttpClientService.KEY.get();
    TraceContext trace = Tracer.currentContext();

    Map<String, Future<ClientResponse>> futures = new LinkedHashMap<>(tasks.size());
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      for (PooledTask task : tasks) {
        Future<ClientResponse> future =
            executor.submit(() -> runInContext(app, service, trace, task));
        futures.put(task.key(), future);
      }

      Map<String, ClientResponse> results = new LinkedHashMap<>(tasks.size());
      for (Map.Entry<String, Future<ClientResponse>> entry : futures.entrySet()) {
        try {
          results.put(entry.getKey(), entry.getValue().get());
        } catch (ExecutionException e) {
          cancelRemaining(futures);
          Throwable cause = e.getCause();
          if (cause instanceof RuntimeException re) {
            throw re;
          }
          if (cause instanceof Error err) {
            throw err;
          }
          throw new RuntimeException(cause);
        } catch (InterruptedException e) {
          cancelRemaining(futures);
          Thread.currentThread().interrupt();
          throw new HttpConnectionException("interrupted while awaiting pooled HTTP requests", false, e);
        }
      }
      return Collections.unmodifiableMap(results);
    }
  }

  private static ClientResponse runInContext(
      @Nullable Application app,
      HttpClientService service,
      @Nullable TraceContext trace,
      PooledTask task)
      throws Exception {
    Callable<ClientResponse> work =
        () -> task.request().sendWith(service, task.method(), task.url());
    if (trace != null) {
      Callable<ClientResponse> inner = work;
      work = () -> ScopedValue.where(Tracer.CURRENT, trace).call(inner::call);
    }
    if (app != null) {
      return app.call(work);
    }
    return work.call();
  }

  private static void cancelRemaining(Map<String, Future<ClientResponse>> futures) {
    for (Future<ClientResponse> future : futures.values()) {
      future.cancel(true);
    }
  }
}
