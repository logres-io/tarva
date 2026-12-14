package app.bootstrap;

import dev.seroni.inertia.InertiaRoot;
import dev.seroni.view.ViewEngine;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Minimal HTML shell view engine for the example app's Inertia demo route (`/inertia`).
public final class AppShellViewEngine implements ViewEngine {

  @Override
  public boolean exists(String name) {
    return "app".equals(name);
  }

  @Override
  public String render(String name, Map<String, @Nullable Object> params) {
    Object page = params.get("page");
    if (page instanceof InertiaRoot root) {
      return "<!doctype html><html><head><meta charset=\"utf-8\">"
          + root.head().value()
          + "</head><body>"
          + root.body().value()
          + "</body></html>";
    }
    return "<!doctype html><html><body></body></html>";
  }
}
