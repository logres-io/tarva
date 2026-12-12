package io.belac.larajava.httpclient;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.InstantSource;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/// Application HTTP client service backed by JDK 27's [HttpClient] on virtual threads, with a
/// per-application [HttpFake] slot for zero-network tests.
public final class HttpClientService implements AutoCloseable {

  public static final ServiceKey<HttpClientService> KEY = ServiceKey.create("http_client");

  private final InstantSource clock;
  private final PendingRequest defaults;
  private final Object clientLock = new Object();
  private volatile @Nullable HttpClient jdkClient;
  private volatile @Nullable ExecutorService virtualExecutor;
  private volatile @Nullable HttpFake fake;

  public HttpClientService(InstantSource clock, PendingRequest defaults) {
    this.clock = clock;
    this.defaults = defaults;
  }

  public static HttpClientService boot(BootContext ctx) {
    HttpClientService service = new HttpClientService(ctx.clock(), PendingRequest.defaults());
    ctx.onClose(service::close);
    return service;
  }

  public static HttpClientService boot(BootContext ctx, PendingRequest defaults) {
    HttpClientService service = new HttpClientService(ctx.clock(), defaults);
    ctx.onClose(service::close);
    return service;
  }

  public PendingRequest request() {
    return defaults;
  }

  InstantSource clock() {
    return clock;
  }

  @Nullable HttpFake fake() {
    return fake;
  }

  void installFake(HttpFake newFake) {
    synchronized (clientLock) {
      if (this.fake != null) {
        throw new IllegalStateException("an HttpFake is already installed on this application");
      }
      this.fake = newFake;
    }
  }

  HttpClient jdkClient(Duration connectTimeout) {
    HttpClient c = jdkClient;
    if (c != null) {
      return c;
    }
    synchronized (clientLock) {
      c = jdkClient;
      if (c != null) {
        return c;
      }
      ExecutorService exec = Executors.newThreadPerTaskExecutor(Threads.virtual("http-client"));
      virtualExecutor = exec;
      c = HttpClient.newBuilder()
          .executor(exec)
          .connectTimeout(connectTimeout)
          .followRedirects(HttpClient.Redirect.NORMAL)
          .build();
      jdkClient = c;
      return c;
    }
  }

  @Override
  public void close() {
    HttpClient c = jdkClient;
    if (c != null) {
      c.close();
    }
    ExecutorService exec = virtualExecutor;
    if (exec != null) {
      exec.close();
    }
  }
}
