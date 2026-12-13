package io.belac.larajava.inertia;

import io.belac.larajava.http.Request;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Turns a page's props into the values the client receives, as the request's partial reload
/// headers ask, and gathers what the page object says about them.
final class PropResolver {

  private static final Logger LOG = LoggerFactory.getLogger(PropResolver.class);

  private final @Nullable PartialReload reload;
  private final boolean visit;
  private final List<String> reset;
  private final List<String> loaded;
  private final boolean scrollPrepend;
  private final InstantSource clock;

  final List<String> sharedProps = new ArrayList<>();
  final List<String> mergeProps = new ArrayList<>();
  final List<String> prependProps = new ArrayList<>();
  final List<String> deepMergeProps = new ArrayList<>();
  final List<String> matchPropsOn = new ArrayList<>();
  final List<String> rescuedProps = new ArrayList<>();
  final Map<String, List<String>> deferredProps = new TreeMap<>();
  final Map<String, Map<String, @Nullable Object>> onceProps = new TreeMap<>();
  final Map<String, Map<String, @Nullable Object>> scrollProps = new TreeMap<>();
  final Map<String, Map<String, String>> liveProps = new TreeMap<>();

  PropResolver(Request request, String component, InstantSource clock) {
    this.visit = request.header(InertiaHeaders.INERTIA) != null;
    this.reset = list(request.header(InertiaHeaders.RESET));
    this.loaded = list(request.header(InertiaHeaders.EXCEPT_ONCE));
    this.scrollPrepend =
        "prepend".equalsIgnoreCase(request.header(InertiaHeaders.INFINITE_SCROLL_MERGE_INTENT));
    this.clock = clock;
    this.reload = component.equals(request.header(InertiaHeaders.PARTIAL_COMPONENT))
        ? new PartialReload(
            list(request.header(InertiaHeaders.PARTIAL_DATA)),
            list(request.header(InertiaHeaders.PARTIAL_EXCEPT)))
        : null;
  }

  /// The items of a comma-separated header, trimmed, without the empty ones.
  static List<String> list(@Nullable String header) {
    if (header == null || header.isEmpty()) {
      return List.of();
    }
    List<String> items = new ArrayList<>(4);
    int start = 0;
    while (start <= header.length()) {
      int comma = header.indexOf(',', start);
      int end = comma < 0 ? header.length() : comma;
      String item = header.substring(start, end).strip();
      if (!item.isEmpty()) {
        items.add(item);
      }
      start = end + 1;
    }
    return items;
  }

  /// The page's props, with the shared props first so the page's own replace them. The keys
  /// merge before their dots are unpacked, so a page's `auth.can` joins a shared `auth.user`.
  Map<String, @Nullable Object> resolve(Map<String, ?> shared, Map<String, ?> props) {
    for (String key : shared.keySet()) {
      int dot = key.indexOf('.');
      String name = dot < 0 ? key : key.substring(0, dot);
      if (!sharedProps.contains(name)) {
        sharedProps.add(name);
      }
    }
    sharedProps.sort(null);

    Map<String, @Nullable Object> all = new LinkedHashMap<>((shared.size() + props.size()) * 2);
    all.putAll(shared);
    all.putAll(props);
    return props(unpack(all), "", false);
  }

  private Map<String, @Nullable Object> props(
      Map<String, ?> props, String prefix, boolean parentResolved) {
    Map<String, @Nullable Object> result = new LinkedHashMap<>(props.size() * 2);
    for (String key : sortedKeys(props)) {
      String path = prefix.isEmpty() ? key : prefix + "." + key;
      Object raw = props.get(key);
      Prop prop = raw instanceof Prop p ? p : new Prop(raw, PropLoad.EAGER);
      PartialReload asked = reload;
      if (asked != null && prop.load() != PropLoad.ALWAYS && !parentResolved && !asked.wants(path)) {
        continue;
      }
      if (!resolveInto(result, key, raw, prop, path, parentResolved)) {
        continue;
      }
    }
    return result;
  }

  /// Puts the prop's value under `key`, running its supplier, and reports false when the page
  /// leaves the prop out.
  private boolean resolveInto(
      Map<String, @Nullable Object> result,
      String key,
      @Nullable Object raw,
      Prop prop,
      String path,
      boolean parentResolved) {
    if (reload == null && skipsFullVisit(prop, path)) {
      return false;
    }
    Object value = prop.value();
    if (isSupplier(value)) {
      try {
        value = call(value);
      } catch (RuntimeException e) {
        if (!prop.rescued()) {
          throw e;
        }
        return rescued(path, e);
      } catch (Exception e) {
        if (!prop.rescued()) {
          throw new InertiaException("the prop " + path + " failed", e);
        }
        return rescued(path, e);
      }
    }
    // A supplier may return a Prop, which then takes part like one.
    if (value instanceof Prop inner) {
      return resolveInto(result, key, raw, inner, path, parentResolved);
    }
    collect(prop, path, value);

    Map<String, ?> nested = asProps(value);
    if (nested != null) {
      // A reload takes a supplier's map whole.
      boolean wasMap = asProps(raw) != null;
      result.put(key, props(nested, path, parentResolved || !wasMap));
    } else {
      result.put(key, value);
    }
    return true;
  }

  private boolean rescued(String path, Exception e) {
    LOG.atError()
        .setMessage("an Inertia prop failed and the page was sent without it")
        .addKeyValue("prop", path)
        .setCause(e)
        .log();
    rescuedProps.add(path);
    return false;
  }

  static boolean isSupplier(@Nullable Object value) {
    return value instanceof PropSupplier || value instanceof Supplier<?> || value instanceof Callable<?>;
  }

  static @Nullable Object call(@Nullable Object supplier) throws Exception {
    return switch (supplier) {
      case PropSupplier s -> s.get();
      case Supplier<?> s -> s.get();
      case Callable<?> s -> s.call();
      case null, default -> supplier;
    };
  }

  /// A value as nested props, when it is a map whose keys are all strings.
  @SuppressWarnings("unchecked")
  static @Nullable Map<String, ?> asProps(@Nullable Object value) {
    if (!(value instanceof Map<?, ?> map)) {
      return null;
    }
    for (Object key : map.keySet()) {
      if (!(key instanceof String)) {
        return null;
      }
    }
    return (Map<String, ?>) map;
  }

  /// Whether a full visit leaves the prop out; records what the client needs to know of it.
  private boolean skipsFullVisit(Prop prop, String path) {
    if (prop.load() == PropLoad.OPTIONAL || prop.load() == PropLoad.DEFERRED) {
      if (prop.load() == PropLoad.DEFERRED && !alreadyLoaded(prop, path)) {
        deferredProps.computeIfAbsent(prop.group(), k -> new ArrayList<>()).add(path);
      }
      collect(prop, path, null);
      return true;
    }
    if (visit && alreadyLoaded(prop, path)) {
      collectOnce(prop, path);
      return true;
    }
    return false;
  }

  private boolean alreadyLoaded(Prop prop, String path) {
    if (!prop.isOnce() || prop.isFresh()) {
      return false;
    }
    String key = prop.onceKey();
    return loaded.contains(key == null || key.isEmpty() ? path : key);
  }

  /// Records how the client merges and keeps the prop. A partial reload describes only the
  /// props it asks for.
  private void collect(Prop prop, String path, @Nullable Object resolvedValue) {
    PartialReload asked = reload;
    if (asked != null && !asked.asksFor(path)) {
      return;
    }
    if (prop.isScroll()) {
      ScrollMetadata meta = prop.scrollMetadata();
      if (meta == null && resolvedValue instanceof Scrollable scrollable) {
        meta = scrollable.scrollMetadata();
      }
      String wrapper = meta != null ? meta.wrapper() : prop.scrollWrapper();
      if (!reset.contains(path)) {
        String targetPath = wrapper.isEmpty() ? path : path + "." + wrapper;
        if (scrollPrepend) {
          prependProps.add(targetPath);
        } else {
          mergeProps.add(targetPath);
        }
        for (String field : prop.matchesOn()) {
          matchPropsOn.add(targetPath + "." + field);
        }
      }
      if (meta != null) {
        Map<String, @Nullable Object> scrollMap = new LinkedHashMap<>(8);
        scrollMap.put("pageName", meta.pageName());
        scrollMap.put("previousPage", meta.previousPage());
        scrollMap.put("nextPage", meta.nextPage());
        scrollMap.put("currentPage", meta.currentPage());
        scrollProps.put(path, scrollMap);
      }
    } else if (prop.merging() != PropMerge.NONE && !reset.contains(path)) {
      if (prop.merging() == PropMerge.DEEP) {
        deepMergeProps.add(path);
      } else if (!prop.appendsAt().isEmpty() || !prop.prependsAt().isEmpty()) {
        for (String at : prop.appendsAt()) {
          mergeProps.add(path + "." + at);
        }
        for (String at : prop.prependsAt()) {
          prependProps.add(path + "." + at);
        }
      } else if (prop.merging() == PropMerge.APPEND) {
        mergeProps.add(path);
      } else {
        prependProps.add(path);
      }
      for (String field : prop.matchesOn()) {
        matchPropsOn.add(path + "." + field);
      }
    }
    LivePropConfig live = prop.live();
    if (live != null) {
      Map<String, String> liveMap = new LinkedHashMap<>(4);
      liveMap.put("channel", live.channel());
      liveMap.put("event", live.event());
      liveProps.put(path, liveMap);
    }
    collectOnce(prop, path);
  }

  private void collectOnce(Prop prop, String path) {
    if (!prop.isOnce()) {
      return;
    }
    Long expiresAt = null;
    Duration ttl = prop.ttl();
    Instant expires = prop.expires();
    if (ttl != null) {
      expiresAt = clock.instant().plus(ttl).toEpochMilli();
    } else if (expires != null) {
      expiresAt = expires.toEpochMilli();
    }
    // Where the prop is, and when the client's copy expires, in milliseconds since the epoch;
    // null for never. A map, so the names reach the client as the protocol spells them.
    Map<String, @Nullable Object> kept = new LinkedHashMap<>(4);
    kept.put("prop", path);
    kept.put("expiresAt", expiresAt);
    String key = prop.onceKey();
    onceProps.put(key == null || key.isEmpty() ? path : key, kept);
  }

  private static String[] sortedKeys(Map<String, ?> props) {
    String[] keys = props.keySet().toArray(new String[0]);
    Arrays.sort(keys);
    return keys;
  }

  /// The props with each dotted key, such as `auth.user`, set as a nested prop.
  static Map<String, @Nullable Object> unpack(Map<String, ?> props) {
    Map<String, @Nullable Object> result = new LinkedHashMap<>(props.size() * 2);
    List<String> dotted = null;
    for (String key : sortedKeys(props)) {
      if (key.indexOf('.') >= 0) {
        if (dotted == null) {
          dotted = new ArrayList<>(4);
        }
        dotted.add(key);
      } else {
        result.put(key, props.get(key));
      }
    }
    if (dotted != null) {
      for (String key : dotted) {
        set(result, key.split("\\.", -1), 0, props.get(key));
      }
    }
    return result;
  }

  /// Sets `value` at the path of segments inside `node`. The maps on the path are copied, so
  /// the props a handler passed stay as they were. A supplier or [Prop] on the path keeps its
  /// behaviour: the value joins its result.
  private static void set(
      Map<String, @Nullable Object> node, String[] segments, int at, @Nullable Object value) {
    String key = segments[at];
    if (at == segments.length - 1) {
      node.put(key, value);
      return;
    }
    node.put(key, mergeInto(node.get(key), segments, at + 1, value));
  }

  private static @Nullable Object mergeInto(
      @Nullable Object target, String[] segments, int at, @Nullable Object value) {
    if (target instanceof Prop prop) {
      return prop.withValue(mergeInto(prop.value(), segments, at, value));
    }
    if (isSupplier(target)) {
      PropSupplier joined = () -> mergeInto(call(target), segments, at, value);
      return joined;
    }
    Map<String, ?> existing = asProps(target);
    Map<String, @Nullable Object> nested = new LinkedHashMap<>();
    if (existing != null) {
      nested.putAll(existing);
    }
    set(nested, segments, at, value);
    return nested;
  }
}
