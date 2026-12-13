package io.belac.larajava.telemetry;

import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/// Mutable active OpenTelemetry span that exports an immutable [SpanData] snapshot once when
/// closed.
public final class Span implements AutoCloseable {

  private final TraceContext context;
  private final @Nullable String parentSpanId;
  private final String name;
  private final SpanKind kind;
  private final Instant startTime;
  private final InstantSource clock;
  private final SpanExporter exporter;
  private final Map<String, Object> attributes = new LinkedHashMap<>();
  private SpanStatus status = SpanStatus.UNSET;
  private @Nullable String statusMessage;
  private final AtomicBoolean ended = new AtomicBoolean();

  Span(
      TraceContext context,
      @Nullable String parentSpanId,
      String name,
      SpanKind kind,
      InstantSource clock,
      SpanExporter exporter) {
    this.context = context;
    this.parentSpanId = parentSpanId;
    this.name = name;
    this.kind = kind;
    this.clock = clock;
    this.startTime = clock.instant();
    this.exporter = exporter;
  }

  public TraceContext context() {
    return context;
  }

  public Span setAttribute(String key, @Nullable Object value) {
    if (value != null && !ended.get()) {
      attributes.put(key, value);
    }
    return this;
  }

  public Span setStatus(SpanStatus status) {
    return setStatus(status, null);
  }

  public Span setStatus(SpanStatus status, @Nullable String message) {
    if (!ended.get()) {
      this.status = status;
      this.statusMessage = message;
    }
    return this;
  }

  public Span recordException(Throwable error) {
    if (!ended.get()) {
      attributes.put("exception.type", error.getClass().getName());
      if (error.getMessage() != null) {
        attributes.put("exception.message", error.getMessage());
      }
      this.status = SpanStatus.ERROR;
      this.statusMessage = error.getMessage();
    }
    return this;
  }

  @Override
  public void close() {
    if (!ended.compareAndSet(false, true)) {
      return;
    }
    SpanData data =
        new SpanData(
            context.traceId(),
            context.spanId(),
            parentSpanId,
            name,
            kind,
            startTime,
            clock.instant(),
            status,
            statusMessage,
            attributes);
    exporter.export(List.of(data));
  }
}
