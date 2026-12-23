package dev.tarva.httpclient;

import dev.tarva.concurrent.Threads;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/// Application HTTP client service backed by JDK 27's [HttpClient] on virtual threads, with a
/// per-application [HttpFake] slot for zero-network tests.
public final class HttpClientService implements AutoCloseable {

  public static final ServiceKey<HttpClientService> KEY = ServiceKey.create("http_client");

  // Looked up by name because Java 25, which the GraalVM native build compiles for, has no HTTP_3.
  private static final HttpClient.@Nullable Version HTTP_3 = findVersion("HTTP_3");

  private final InstantSource clock;
  private final PendingRequest defaults;
  private final Object clientLock = new Object();
  private final ConcurrentHashMap<ClientConfigKey, HttpClient> jdkClients =
      new ConcurrentHashMap<>();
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

  void replaceFake(@Nullable HttpFake newFake) {
    synchronized (clientLock) {
      this.fake = newFake;
    }
  }

  static HttpClient.@Nullable Version findVersion(String name) {
    for (HttpClient.Version version : HttpClient.Version.values()) {
      if (version.name().equals(name)) {
        return version;
      }
    }
    return null;
  }

  /// The JDK's HTTP/3 version, or an exception on a JDK without one.
  static HttpClient.Version requireHttp3() {
    HttpClient.Version version = HTTP_3;
    if (version == null) {
      throw new UnsupportedOperationException(
          "HTTP/3 is not available on Java " + Runtime.version().feature() + "; use Java 27");
    }
    return version;
  }

  HttpClient jdkClient(Duration connectTimeout) {
    return jdkClient(new ClientConfigKey(connectTimeout, true, true, false));
  }

  HttpClient jdkClient(ClientConfigKey config) {
    return jdkClients.computeIfAbsent(config, this::buildClient);
  }

  private HttpClient buildClient(ClientConfigKey config) {
    HttpClient.Builder builder = HttpClient.newBuilder()
        .executor(executor())
        .connectTimeout(config.connectTimeout())
        .followRedirects(
            config.followRedirects()
                ? HttpClient.Redirect.NORMAL
                : HttpClient.Redirect.NEVER);
    if (!config.verifyTls()) {
      builder.sslContext(InsecureTrustManager.sslContext());
    }
    if (config.http3()) {
      builder.version(requireHttp3());
    }
    return builder.build();
  }

  private ExecutorService executor() {
    ExecutorService exec = virtualExecutor;
    if (exec != null) {
      return exec;
    }
    synchronized (clientLock) {
      exec = virtualExecutor;
      if (exec != null) {
        return exec;
      }
      exec = Executors.newThreadPerTaskExecutor(Threads.virtual("http-client"));
      virtualExecutor = exec;
      return exec;
    }
  }

  @Override
  public void close() {
    for (HttpClient client : jdkClients.values()) {
      client.close();
    }
    jdkClients.clear();
    ExecutorService exec = virtualExecutor;
    if (exec != null) {
      exec.close();
    }
  }
}
