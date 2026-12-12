package io.belac.larajava.view;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Static entry point for rendering views and sharing per-request view data.
public final class Views {

  private Views() {}

  public static ViewRegistry registry() {
    return ViewRegistry.KEY.get();
  }

  public static boolean exists(String name) {
    return registry().exists(name);
  }

  /// Starts a [ViewResponse] builder for `name` with no initial data.
  public static ViewResponse make(String name) {
    return new ViewResponse(name, Map.of());
  }

  /// Starts a [ViewResponse] builder for `name` with `data`.
  public static ViewResponse make(String name, Map<String, ?> data) {
    Map<String, @Nullable Object> copy = new LinkedHashMap<>(data.size());
    copy.putAll(data);
    return new ViewResponse(name, copy);
  }

  /// Starts a [ViewResponse] builder for `name` with `key, value` pairs.
  public static ViewResponse make(String name, @Nullable Object... pairs) {
    return new ViewResponse(name, mapOf(pairs));
  }

  /// Renders `name` directly into a `200 OK` HTML [Response].
  public static Response of(String name) {
    return make(name).toResponse();
  }

  /// Renders `name` with `data` directly into a `200 OK` HTML [Response].
  public static Response of(String name, Map<String, ?> data) {
    return make(name, data).toResponse();
  }

  /// Renders `name` with `key, value` pairs directly into a `200 OK` HTML [Response].
  public static Response of(String name, @Nullable Object... pairs) {
    return make(name, pairs).toResponse();
  }

  /// Renders `name` to trusted [Html] (for emails, reports, or non-HTTP contexts).
  public static Html render(String name, Map<String, ?> data) {
    return make(name, data).render();
  }

  /// Renders `name` with `key, value` pairs to trusted [Html].
  public static Html render(String name, @Nullable Object... pairs) {
    return make(name, pairs).render();
  }

  /// Shares `key -> value` with every view rendered during the current request (typically called
  /// from middleware).
  @SuppressWarnings("unchecked")
  public static void share(String key, @Nullable Object value) {
    Object existing = Current.attribute(ViewRegistry.REQUEST_SHARED_ATTR);
    Map<String, @Nullable Object> map;
    if (existing instanceof Map<?, ?> m) {
      map = (Map<String, @Nullable Object>) m;
    } else {
      map = new LinkedHashMap<>(4);
      Current.setAttribute(ViewRegistry.REQUEST_SHARED_ATTR, map);
    }
    map.put(key, value);
  }

  private static Map<String, @Nullable Object> mapOf(@Nullable Object... pairs) {
    if (pairs.length % 2 != 0) {
      throw new IllegalArgumentException("Views takes key, value pairs");
    }
    Map<String, @Nullable Object> map = new LinkedHashMap<>(pairs.length / 2);
    for (int i = 0; i < pairs.length; i += 2) {
      if (!(pairs[i] instanceof String k)) {
        throw new IllegalArgumentException("Views key at index " + i + " must be a String");
      }
      map.put(k, pairs[i + 1]);
    }
    return map;
  }
}
