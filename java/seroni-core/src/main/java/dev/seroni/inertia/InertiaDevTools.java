package dev.seroni.inertia;

import dev.seroni.foundation.Current;
import dev.seroni.http.Handler;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

/// Bounded in-memory Inertia DevTools recorder capturing recent Inertia visits (component, status,
/// duration, partial reload status, and prop keys) for inspection during development.
public final class InertiaDevTools implements Middleware {

  private final int maxEntries;
  private final Deque<InertiaDevToolsEntry> entries = new ConcurrentLinkedDeque<>();

  public InertiaDevTools() {
    this(100);
  }

  public InertiaDevTools(int maxEntries) {
    if (maxEntries < 1) {
      throw new IllegalArgumentException("maxEntries must be >= 1");
    }
    this.maxEntries = maxEntries;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Response handle(Request request, Handler next) throws Exception {
    long start = System.nanoTime();
    Response response = next.handle(request);
    if ("true".equalsIgnoreCase(response.header(InertiaHeaders.INERTIA))) {
      long micros = (System.nanoTime() - start) / 1_000L;
      String component = "";
      List<String> propKeys = List.of();
      try {
        Map<String, Object> page =
            Json.read(response.bodyText().getBytes(StandardCharsets.UTF_8), Map.class);
        Object c = page.get("component");
        if (c != null) {
          component = c.toString();
        }
        if (page.get("props") instanceof Map<?, ?> props) {
          List<String> keys = new ArrayList<>(props.size());
          for (Object k : props.keySet()) {
            keys.add(String.valueOf(k));
          }
          propKeys = keys;
        }
      } catch (RuntimeException ignored) {
      }
      boolean partial = request.header(InertiaHeaders.PARTIAL_DATA) != null;
      String url =
          request.rawQuery() == null ? request.path() : request.path() + "?" + request.rawQuery();
      record(
          new InertiaDevToolsEntry(
              Current.app().clock().instant(),
              request.method().name(),
              url,
              component,
              response.status(),
              micros,
              partial,
              propKeys));
    }
    return response;
  }

  /// HTTP handler returning all recorded entries as JSON (for mounting at e.g. `/_inertia/devtools`).
  public Handler handler() {
    return req -> Response.json(Map.of("entries", entries()));
  }

  public List<InertiaDevToolsEntry> entries() {
    return List.copyOf(entries);
  }

  public void clear() {
    entries.clear();
  }

  private void record(InertiaDevToolsEntry entry) {
    entries.addFirst(entry);
    while (entries.size() > maxEntries) {
      entries.pollLast();
    }
  }
}
