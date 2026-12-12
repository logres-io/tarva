package io.belac.larajava.httpclient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/// Reads Server-Sent Events (SSE) from an [InputStream] per the WHATWG EventSource specification.
public final class SseReader {

  private SseReader() {}

  public static void forEach(InputStream in, Consumer<SseEvent> consumer) {
    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    String event = null;
    String id = null;
    StringBuilder data = new StringBuilder();
    boolean hasData = false;
    try {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.isEmpty()) {
          if (hasData) {
            consumer.accept(new SseEvent(event, data.toString(), id));
            event = null;
            data.setLength(0);
            hasData = false;
          }
          continue;
        }
        if (line.startsWith(":")) {
          continue;
        }
        int colon = line.indexOf(':');
        String field = colon < 0 ? line : line.substring(0, colon);
        String value = colon < 0 ? "" : line.substring(colon + 1);
        if (value.startsWith(" ")) {
          value = value.substring(1);
        }
        switch (field) {
          case "event" -> event = value;
          case "id" -> id = value;
          case "data" -> {
            if (hasData) {
              data.append('\n');
            }
            data.append(value);
            hasData = true;
          }
          default -> {
            // ignore retry and unknown fields
          }
        }
      }
      if (hasData) {
        consumer.accept(new SseEvent(event, data.toString(), id));
      }
    } catch (IOException e) {
      throw new UncheckedIOException("failed while reading SSE stream", e);
    }
  }

  public static List<SseEvent> readAll(InputStream in) {
    List<SseEvent> out = new ArrayList<>();
    forEach(in, out::add);
    return List.copyOf(out);
  }
}
