package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import io.belac.larajava.context.Context;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/// Wraps a serialized job payload with active [Context] visible and hidden maps when present,
/// staying zero-overhead (raw payload JSON unchanged) when no context is set.
@ValueBased
record JobEnvelope(String payloadJson, Map<String, Object> visible, Map<String, Object> hidden) {

  private static final String MARKER = "{\"__larajava_ctx\":true,";

  static String encode(String payloadJson) {
    Map<String, Object> vis = Context.all();
    Map<String, Object> hid = Context.allHidden();
    if (vis.isEmpty() && hid.isEmpty()) {
      return payloadJson;
    }
    Map<String, Object> envelope = new LinkedHashMap<>(4);
    envelope.put("__larajava_ctx", Boolean.TRUE);
    envelope.put("payload", payloadJson);
    if (!vis.isEmpty()) {
      envelope.put("visible", vis);
    }
    if (!hid.isEmpty()) {
      envelope.put("hidden", hid);
    }
    return Json.string(envelope);
  }

  @SuppressWarnings("unchecked")
  static JobEnvelope decode(String rawJson) {
    if (!rawJson.startsWith(MARKER)) {
      return new JobEnvelope(rawJson, Map.of(), Map.of());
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
    return new JobEnvelope(innerJson, vis, hid);
  }
}
