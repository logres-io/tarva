package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/// A single Server-Sent Event parsed from an `event-stream` response body.
@ValueBased
public record SseEvent(@Nullable String event, String data, @Nullable String id) {

  /// Decodes [#data()] as JSON into `type`.
  public <T> T json(Class<T> type) {
    try {
      return Json.read(data.getBytes(StandardCharsets.UTF_8), type);
    } catch (JacksonException e) {
      throw new HttpDecodeException("failed to decode SSE event JSON", e);
    }
  }
}
