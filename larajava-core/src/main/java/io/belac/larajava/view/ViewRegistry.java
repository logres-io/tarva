package io.belac.larajava.view;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.validation.ValidationErrors;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Registry of [ViewEngine]s and global shared view data, bound via [ViewRegistry#KEY].
public final class ViewRegistry {

  public static final ServiceKey<ViewRegistry> KEY = ServiceKey.create("views");
  static final String REQUEST_SHARED_ATTR = "larajava.view.shared";

  private final List<ViewEngine> engines;
  private final ConcurrentHashMap<String, Object> globalShared = new ConcurrentHashMap<>();

  public ViewRegistry(List<ViewEngine> engines) {
    this.engines = List.copyOf(engines);
  }

  public static ViewRegistry of(ViewEngine... engines) {
    return new ViewRegistry(List.of(engines));
  }

  public ViewRegistry share(String key, Object value) {
    globalShared.put(key, value);
    return this;
  }

  public boolean exists(String name) {
    for (ViewEngine engine : engines) {
      if (engine.exists(name)) {
        return true;
      }
    }
    return false;
  }

  public Html render(String name, Map<String, @Nullable Object> directData) {
    return render(name, directData, null);
  }

  public Html render(
      String name,
      Map<String, @Nullable Object> directData,
      @Nullable ValidationErrors inlineErrors) {
    for (ViewEngine engine : engines) {
      if (engine.exists(name)) {
        Map<String, @Nullable Object> shared = mergedShared();
        Map<String, @Nullable Object> params = new LinkedHashMap<>(shared.size() + directData.size() + 1);
        params.putAll(shared);
        params.putAll(directData);
        params.putIfAbsent("lv", new ViewHelpers(inlineErrors, shared));
        return Html.raw(engine.render(name, params));
      }
    }
    throw new ViewException("view '" + name + "' not found");
  }

  @SuppressWarnings("unchecked")
  private Map<String, @Nullable Object> mergedShared() {
    Map<String, @Nullable Object> merged = new LinkedHashMap<>(globalShared);
    Object reqAttr = Current.attribute(REQUEST_SHARED_ATTR);
    if (reqAttr instanceof Map<?, ?> reqMap) {
      for (Map.Entry<?, ?> e : reqMap.entrySet()) {
        if (e.getKey() instanceof String k) {
          merged.put(k, e.getValue());
        }
      }
    }
    return Collections.unmodifiableMap(merged);
  }

  public List<ViewEngine> engines() {
    return new ArrayList<>(engines);
  }
}
