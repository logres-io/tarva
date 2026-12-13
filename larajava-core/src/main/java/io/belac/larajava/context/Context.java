package io.belac.larajava.context;

import io.belac.larajava.foundation.Current;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Scoped request/job logging context (matching Laravel's `Context` facade).
///
/// Backed by `ScopedValue` (never `ThreadLocal`) and automatically anchored to the active HTTP
/// request scope when inside a request, or explicitly scoped via [#scope(Runnable)] /
/// [#scope(Callable)] in commands, jobs, and tests. Visible entries are emitted automatically on
/// every structured log line written by `larajava-logging`; hidden entries are omitted from logs
/// while remaining readable via [#getHidden(String)].
public final class Context {

  private static final ScopedValue<ContextStore> SCOPED = ScopedValue.newInstance();
  private static final String REQUEST_ATTR = "larajava.context";

  private Context() {}

  /// Runs `body` inside a fresh isolated context scope.
  public static void scope(Runnable body) {
    ScopedValue.where(SCOPED, new ContextStore()).run(body);
  }

  /// Runs `body` inside a fresh isolated context scope.
  public static <T extends @Nullable Object> T scope(Callable<T> body) throws Exception {
    return ScopedValue.where(SCOPED, new ContextStore()).call(body::call);
  }

  /// Runs `body` inside a context pre-populated with `visible` and `hidden` maps (for example
  /// when propagating context into queued jobs).
  public static <T extends @Nullable Object> T scope(
      Map<String, ?> visible, Map<String, ?> hidden, Callable<T> body) throws Exception {
    return ScopedValue.where(SCOPED, new ContextStore(visible, hidden)).call(body::call);
  }

  public static boolean isBound() {
    return SCOPED.isBound() || Current.inRequest();
  }

  public static void add(String key, @Nullable Object value) {
    store(true).add(key, value);
  }

  public static void add(Map<String, ?> values) {
    ContextStore s = store(true);
    values.forEach(s::add);
  }

  public static void addIf(String key, @Nullable Object value) {
    store(true).addIf(key, value);
  }

  public static void addHidden(String key, @Nullable Object value) {
    store(true).addHidden(key, value);
  }

  public static void addHiddenIf(String key, @Nullable Object value) {
    store(true).addHiddenIf(key, value);
  }

  public static void push(String key, Object... values) {
    store(true).push(key, values);
  }

  public static @Nullable Object get(String key) {
    ContextStore s = store(false);
    return s == null ? null : s.get(key);
  }

  public static <T> @Nullable T get(String key, Class<T> type) {
    Object v = get(key);
    return type.isInstance(v) ? type.cast(v) : null;
  }

  public static @Nullable Object getHidden(String key) {
    ContextStore s = store(false);
    return s == null ? null : s.getHidden(key);
  }

  public static boolean has(String key) {
    ContextStore s = store(false);
    return s != null && s.has(key);
  }

  public static boolean hasHidden(String key) {
    ContextStore s = store(false);
    return s != null && s.hasHidden(key);
  }

  public static void forget(String... keys) {
    ContextStore s = store(false);
    if (s == null) {
      return;
    }
    for (String k : keys) {
      s.forget(k);
    }
  }

  public static void forgetHidden(String... keys) {
    ContextStore s = store(false);
    if (s == null) {
      return;
    }
    for (String k : keys) {
      s.forgetHidden(k);
    }
  }

  /// All visible context entries (empty map with zero allocation when no context is set).
  public static Map<String, Object> all() {
    ContextStore s = store(false);
    return s == null || s.isEmpty() ? Map.of() : s.all();
  }

  public static Map<String, Object> allHidden() {
    ContextStore s = store(false);
    return s == null ? Map.of() : s.allHidden();
  }

  public static Map<String, Object> only(String... keys) {
    Map<String, Object> all = all();
    if (all.isEmpty()) {
      return Map.of();
    }
    Map<String, Object> out = new LinkedHashMap<>();
    for (String k : keys) {
      if (all.containsKey(k)) {
        out.put(k, all.get(k));
      }
    }
    return Map.copyOf(out);
  }

  public static Map<String, Object> except(String... keys) {
    Map<String, Object> all = all();
    if (all.isEmpty()) {
      return Map.of();
    }
    Map<String, Object> out = new LinkedHashMap<>(all);
    for (String k : keys) {
      out.remove(k);
    }
    return Map.copyOf(out);
  }

  private static @Nullable ContextStore store(boolean create) {
    if (SCOPED.isBound()) {
      return SCOPED.get();
    }
    if (Current.inRequest()) {
      Object existing = Current.requestAttribute(REQUEST_ATTR);
      if (existing instanceof ContextStore cs) {
        return cs;
      }
      if (!create) {
        return null;
      }
      ContextStore fresh = new ContextStore();
      Current.setRequestAttribute(REQUEST_ATTR, fresh);
      return fresh;
    }
    if (create) {
      throw new IllegalStateException(
          "No Context scope is active: use Context inside an HTTP request or Context.scope(...)");
    }
    return null;
  }
}
