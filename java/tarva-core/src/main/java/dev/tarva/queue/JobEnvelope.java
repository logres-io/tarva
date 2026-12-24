package dev.tarva.queue;

import dev.tarva.ValueBased;
import dev.tarva.context.Context;
import dev.tarva.json.Json;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Wraps a serialized job payload with active [Context] visible and hidden maps and W3C
/// `traceparent` when present, staying zero-overhead (raw payload JSON unchanged) when neither
/// context nor trace context is set.
@ValueBased
record JobEnvelope(
    String payloadJson,
    Map<String, Object> visible,
    Map<String, Object> hidden,
    @Nullable String traceparent) {

  private static final String MARKER = "{\"__tarva_ctx\":true,";

  static String encode(String payloadJson) {
    Map<String, Object> vis = Context.all();
    Map<String, Object> hid = Context.allHidden();
    TraceContext trace = Tracer.currentContext();
    return encode(payloadJson, vis, hid, trace != null ? trace.toTraceparent() : null);
  }

  /// This job's context with another payload.
  String encodeWith(String otherPayloadJson) {
    return encode(otherPayloadJson, visible, hidden, traceparent);
  }

  private static String encode(
      String payloadJson,
      Map<String, Object> vis,
      Map<String, Object> hid,
      @Nullable String traceparent) {
    if (vis.isEmpty() && hid.isEmpty() && traceparent == null) {
      return payloadJson;
    }
    Map<String, Object> envelope = new LinkedHashMap<>(5);
    envelope.put("__tarva_ctx", Boolean.TRUE);
    envelope.put("payload", payloadJson);
    if (!vis.isEmpty()) {
      envelope.put("visible", vis);
    }
    if (!hid.isEmpty()) {
      envelope.put("hidden", hid);
    }
    if (traceparent != null) {
      envelope.put("traceparent", traceparent);
    }
    return Json.string(envelope);
  }

  @SuppressWarnings("unchecked")
  static JobEnvelope decode(String rawJson) {
    if (!rawJson.startsWith(MARKER)) {
      return new JobEnvelope(rawJson, Map.of(), Map.of(), null);
    }
    Map<String, Object> parsed =
        Json.read(rawJson.getBytes(StandardCharsets.UTF_8), Map.class);
    Object payloadObj = parsed.get("payload");
    String innerJson = payloadObj instanceof String s ? s : rawJson;
    Map<String, Object> vis =
        parsed.get("visible") instanceof Map<?, ?> m
            ? (Map<String, Object>) m
            : Map.of();
    Map<String, Object> hid =
        parsed.get("hidden") instanceof Map<?, ?> m
            ? (Map<String, Object>) m
            : Map.of();
    String traceparent =
        parsed.get("traceparent") instanceof String s && !s.isBlank() ? s : null;
    return new JobEnvelope(innerJson, vis, hid, traceparent);
  }
}
