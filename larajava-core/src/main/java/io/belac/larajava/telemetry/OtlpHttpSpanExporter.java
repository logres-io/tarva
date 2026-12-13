package io.belac.larajava.telemetry;

import io.belac.larajava.httpclient.Http;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Exports spans over OTLP/HTTP v1 JSON (`POST <endpoint>/v1/traces`) using Larajava's [Http]
/// client (works cleanly on virtual threads and is directly testable via `HttpFake`).
public final class OtlpHttpSpanExporter implements SpanExporter {

  private static final Logger LOG = LoggerFactory.getLogger(OtlpHttpSpanExporter.class);

  private final String serviceName;
  private final String tracesEndpoint;
  private final Map<String, String> headers;
  private final Duration timeout;

  public OtlpHttpSpanExporter(String serviceName, String endpoint) {
    this(serviceName, endpoint, Map.of(), Duration.ofSeconds(5));
  }

  public OtlpHttpSpanExporter(
      String serviceName, String endpoint, Map<String, String> headers, Duration timeout) {
    this.serviceName = serviceName;
    String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
    this.tracesEndpoint = base.endsWith("/v1/traces") ? base : base + "/v1/traces";
    this.headers = Map.copyOf(headers);
    this.timeout = timeout;
  }

  @Override
  public void export(List<SpanData> spans) {
    if (spans.isEmpty()) {
      return;
    }
    Map<String, Object> payload = buildOtlpPayload(serviceName, spans);
    try {
      var req = Http.headers(headers).timeout(timeout).json(payload);
      var res = req.post(tracesEndpoint);
      if (!res.successful()) {
        LOG.atWarn()
            .setMessage("otlp span export rejected")
            .addKeyValue("endpoint", tracesEndpoint)
            .addKeyValue("status", res.status())
            .log();
      }
    } catch (RuntimeException e) {
      LOG.atWarn()
          .setMessage("otlp span export failed")
          .addKeyValue("endpoint", tracesEndpoint)
          .setCause(e)
          .log();
    }
  }

  static Map<String, Object> buildOtlpPayload(String serviceName, List<SpanData> spans) {
    List<Map<String, Object>> otlpSpans = new ArrayList<>(spans.size());
    for (SpanData s : spans) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("traceId", s.traceId());
      item.put("spanId", s.spanId());
      if (s.parentSpanId() != null) {
        item.put("parentSpanId", s.parentSpanId());
      }
      item.put("name", s.name());
      item.put("kind", s.kind().otlpCode());
      item.put("startTimeUnixNano", Long.toString(toEpochNanos(s.startTime())));
      item.put("endTimeUnixNano", Long.toString(toEpochNanos(s.endTime())));
      if (!s.attributes().isEmpty()) {
        item.put("attributes", encodeAttributes(s.attributes()));
      }
      Map<String, Object> status = new LinkedHashMap<>();
      status.put("code", s.status().otlpCode());
      if (s.statusMessage() != null) {
        status.put("message", s.statusMessage());
      }
      item.put("status", status);
      otlpSpans.add(item);
    }

    Map<String, Object> scope = Map.of("name", "io.belac.larajava");
    Map<String, Object> scopeSpan = Map.of("scope", scope, "spans", otlpSpans);
    Map<String, Object> resource =
        Map.of("attributes", encodeAttributes(Map.of("service.name", serviceName)));
    Map<String, Object> resourceSpan =
        Map.of("resource", resource, "scopeSpans", List.of(scopeSpan));
    return Map.of("resourceSpans", List.of(resourceSpan));
  }

  private static List<Map<String, Object>> encodeAttributes(Map<String, Object> attrs) {
    List<Map<String, Object>> out = new ArrayList<>(attrs.size());
    for (Map.Entry<String, Object> entry : attrs.entrySet()) {
      Object v = entry.getValue();
      Map<String, Object> anyVal;
      if (v instanceof Boolean b) {
        anyVal = Map.of("boolValue", b);
      } else if (v instanceof Integer || v instanceof Long) {
        anyVal = Map.of("intValue", Long.toString(((Number) v).longValue()));
      } else if (v instanceof Double || v instanceof Float) {
        anyVal = Map.of("doubleValue", ((Number) v).doubleValue());
      } else {
        anyVal = Map.of("stringValue", String.valueOf(v));
      }
      out.add(Map.of("key", entry.getKey(), "value", anyVal));
    }
    return out;
  }

  private static long toEpochNanos(Instant instant) {
    return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
  }
}
