package io.belac.larajava.telemetry;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// [SpanExporter] that writes completed spans as structured SLF4J log events (`OTEL_TRACES_EXPORTER=log`).
public final class LogSpanExporter implements SpanExporter {

  private static final Logger LOG = LoggerFactory.getLogger(LogSpanExporter.class);

  @Override
  public void export(List<SpanData> spans) {
    for (SpanData span : spans) {
      long durationMs = Duration.between(span.startTime(), span.endTime()).toMillis();
      LOG.atInfo()
          .setMessage("otel span")
          .addKeyValue("trace_id", span.traceId())
          .addKeyValue("span_id", span.spanId())
          .addKeyValue("parent_span_id", span.parentSpanId() != null ? span.parentSpanId() : "")
          .addKeyValue("span_name", span.name())
          .addKeyValue("span_kind", span.kind().name())
          .addKeyValue("status", span.status().name())
          .addKeyValue("duration_ms", durationMs)
          .log();
    }
  }
}
