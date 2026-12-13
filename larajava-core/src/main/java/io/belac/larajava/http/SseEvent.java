package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import io.belac.larajava.json.Json;
import org.jspecify.annotations.Nullable;

/// One Server-Sent Event frame formatted per the WHATWG EventSource specification.
@ValueBased
public record SseEvent(
    @Nullable String event,
    @Nullable String id,
    @Nullable Long retryMs,
    String data) {

  public static SseEvent data(String data) {
    return new SseEvent(null, null, null, data);
  }

  public static SseEvent of(String event, String data) {
    return new SseEvent(event, null, null, data);
  }

  public static SseEvent json(String event, Object payload) {
    return new SseEvent(event, null, null, Json.string(payload));
  }

  public SseEvent withId(String newId) {
    return new SseEvent(event, newId, retryMs, data);
  }

  public SseEvent withRetry(long millis) {
    return new SseEvent(event, id, millis, data);
  }

  /// Formats this event as a complete SSE wire frame ending with `\n\n`.
  public String format() {
    StringBuilder sb = new StringBuilder(data.length() + 48);
    if (id != null && !id.isEmpty()) {
      sb.append("id: ").append(stripNewlines(id)).append('\n');
    }
    if (event != null && !event.isEmpty()) {
      sb.append("event: ").append(stripNewlines(event)).append('\n');
    }
    if (retryMs != null && retryMs >= 0) {
      sb.append("retry: ").append(retryMs).append('\n');
    }
    String[] lines = data.split("\r\n|\r|\n", -1);
    for (String line : lines) {
      sb.append("data: ").append(line).append('\n');
    }
    sb.append('\n');
    return sb.toString();
  }

  private static String stripNewlines(String s) {
    return s.replace("\r", "").replace("\n", "");
  }
}
