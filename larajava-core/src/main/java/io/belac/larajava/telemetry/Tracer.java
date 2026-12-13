package io.belac.larajava.telemetry;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.time.InstantSource;
import java.util.Locale;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// OpenTelemetry tracer managing [ScopedValue]-bound [TraceContext] propagation and [Span]
/// lifecycle. Bound via [Tracer#KEY].
public final class Tracer {

  public static final ServiceKey<Tracer> KEY = ServiceKey.create("tracer");
  public static final ScopedValue<TraceContext> CURRENT = ScopedValue.newInstance();

  private final String serviceName;
  private final InstantSource clock;
  private volatile SpanExporter exporter;

  public Tracer(String serviceName, InstantSource clock, SpanExporter exporter) {
    this.serviceName = serviceName;
    this.clock = clock;
    this.exporter = exporter;
  }

  /// Service factory reading `OTEL_SERVICE_NAME` (fallback `APP_NAME`),
  /// `OTEL_EXPORTER_OTLP_ENDPOINT`, and `OTEL_TRACES_EXPORTER` (`otlp`, `log`, `none`).
  public static Tracer boot(BootContext ctx) {
    Config cfg = ctx.config();
    String serviceName = cfg.string("otel.service_name", cfg.string("app.name", "larajava"));
    String endpoint = cfg.string("otel.exporter_otlp_endpoint", "");
    String exporterName =
        cfg.string("otel.traces_exporter", !endpoint.isBlank() ? "otlp" : "none")
            .trim()
            .toLowerCase(Locale.ROOT);
    SpanExporter exporter =
        switch (exporterName) {
          case "otlp" ->
              !endpoint.isBlank()
                  ? new OtlpHttpSpanExporter(serviceName, endpoint)
                  : DiscardSpanExporter.INSTANCE;
          case "log" -> new LogSpanExporter();
          default -> DiscardSpanExporter.INSTANCE;
        };
    return new Tracer(serviceName, ctx.clock(), exporter);
  }

  public static @Nullable TraceContext currentContext() {
    return CURRENT.isBound() ? CURRENT.get() : null;
  }

  public String serviceName() {
    return serviceName;
  }

  public SpanExporter exporter() {
    return exporter;
  }

  public Tracer useExporter(SpanExporter newExporter) {
    this.exporter = newExporter;
    return this;
  }

  /// Starts a new span whose parent is the currently bound [TraceContext], if any.
  public Span startSpan(String name) {
    return startSpan(name, SpanKind.INTERNAL, currentContext());
  }

  public Span startSpan(String name, SpanKind kind) {
    return startSpan(name, kind, currentContext());
  }

  public Span startSpan(String name, SpanKind kind, @Nullable TraceContext parent) {
    TraceContext child = parent != null ? parent.createChild() : TraceContext.createRoot();
    String parentId = parent != null ? parent.spanId() : null;
    return new Span(child, parentId, name, kind, clock, exporter);
  }

  /// Runs `body` inside a new span, binding its [TraceContext] via [ScopedValue] and recording
  /// exceptions automatically.
  public <T extends @Nullable Object> T inSpan(
      String name, SpanKind kind, Callable<T> body) throws Exception {
    try (Span span = startSpan(name, kind)) {
      return ScopedValue.where(CURRENT, span.context())
          .call(
              () -> {
                try {
                  T result = body.call();
                  span.setStatus(SpanStatus.OK);
                  return result;
                } catch (Throwable t) {
                  span.recordException(t);
                  throw t;
                }
              });
    }
  }

  public void inSpan(String name, Runnable body) {
    try (Span span = startSpan(name, SpanKind.INTERNAL)) {
      ScopedValue.where(CURRENT, span.context())
          .run(
              () -> {
                try {
                  body.run();
                  span.setStatus(SpanStatus.OK);
                } catch (Throwable t) {
                  span.recordException(t);
                  throw t;
                }
              });
    }
  }
}
