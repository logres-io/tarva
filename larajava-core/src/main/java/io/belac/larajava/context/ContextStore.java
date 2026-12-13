package io.belac.larajava.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Mutable per-request / per-scope key-value store backing [Context]. Uses concurrent maps so
/// child virtual threads spawned via `Tasks.all(...)` can safely read and add entries.
public final class ContextStore {

  private final Map<String, Object> visible = Collections.synchronizedMap(new LinkedHashMap<>());
  private final Map<String, Object> hidden = Collections.synchronizedMap(new LinkedHashMap<>());
  private final ConcurrentHashMap<String, List<Object>> stacks = new ConcurrentHashMap<>();

  public ContextStore() {}

  public ContextStore(Map<String, ?> initialVisible, Map<String, ?> initialHidden) {
    initialVisible.forEach((k, v) -> {
      if (v != null) {
        visible.put(k, v);
      }
    });
    initialHidden.forEach((k, v) -> {
      if (v != null) {
        hidden.put(k, v);
      }
    });
  }

  public void add(String key, @Nullable Object value) {
    if (value == null) {
      visible.remove(key);
    } else {
      visible.put(key, value);
    }
  }

  public void addIf(String key, @Nullable Object value) {
    if (value == null) {
      return;
    }
    synchronized (visible) {
      visible.putIfAbsent(key, value);
    }
  }

  public void addHidden(String key, @Nullable Object value) {
    if (value == null) {
      hidden.remove(key);
    } else {
      hidden.put(key, value);
    }
  }

  public void addHiddenIf(String key, @Nullable Object value) {
    if (value == null) {
      return;
    }
    synchronized (hidden) {
      hidden.putIfAbsent(key, value);
    }
  }

  public void push(String key, Object... values) {
    List<Object> list = stacks.computeIfAbsent(key, k -> Collections.synchronizedList(new ArrayList<>()));
    for (Object v : values) {
      list.add(v);
    }
    visible.put(key, List.copyOf(list));
  }

  public @Nullable Object get(String key) {
    return visible.get(key);
  }

  public @Nullable Object getHidden(String key) {
    return hidden.get(key);
  }

  public boolean has(String key) {
    return visible.containsKey(key);
  }

  public boolean hasHidden(String key) {
    return hidden.containsKey(key);
  }

  public void forget(String key) {
    visible.remove(key);
    stacks.remove(key);
  }

  public void forgetHidden(String key) {
    hidden.remove(key);
  }

  public boolean isEmpty() {
    return visible.isEmpty();
  }

  public Map<String, Object> all() {
    if (visible.isEmpty()) {
      return Map.of();
    }
    synchronized (visible) {
      return Collections.unmodifiableMap(new LinkedHashMap<>(visible));
    }
  }

  public Map<String, Object> allHidden() {
    if (hidden.isEmpty()) {
      return Map.of();
    }
    synchronized (hidden) {
      return Collections.unmodifiableMap(new LinkedHashMap<>(hidden));
    }
  }
}
