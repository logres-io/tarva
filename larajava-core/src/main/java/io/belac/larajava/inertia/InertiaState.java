package io.belac.larajava.inertia;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// What the middleware shares with the pages of one request. Only the request's own thread
/// touches it.
final class InertiaState {

  static final String ATTR = "larajava.inertia";

  final String rootView;
  final String rootId;
  final String version;
  final Map<String, @Nullable Object> shared;
  final @Nullable InertiaSsr ssr;
  boolean encryptHistory;
  boolean withoutSsr;
  @Nullable Map<String, @Nullable Object> viewData;

  InertiaState(
      String rootView,
      String rootId,
      String version,
      Map<String, @Nullable Object> shared,
      @Nullable InertiaSsr ssr,
      boolean encryptHistory) {
    this.rootView = rootView;
    this.rootId = rootId;
    this.version = version;
    this.shared = shared;
    this.ssr = ssr;
    this.encryptHistory = encryptHistory;
  }

  Map<String, @Nullable Object> viewData() {
    Map<String, @Nullable Object> data = viewData;
    if (data == null) {
      data = new LinkedHashMap<>(4);
      viewData = data;
    }
    return data;
  }
}
