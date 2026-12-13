package io.belac.larajava.telemetry;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable completed OpenTelemetry span record ready for export.
@ValueBased
public record SpanData(
    String traceId,
    String spanId,
    @Nullable String parentSpanId,
    String name,
    SpanKind kind,
    Instant startTime,
    Instant endTime,
    SpanStatus status,
    @Nullable String statusMessage,
    Map<String, Object> attributes) {

  public SpanData {
    attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
  }
}
