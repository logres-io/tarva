package io.belac.larajava.inertia;

import io.belac.larajava.view.ViewEngine;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A root view for the Inertia tests: the document that `resources/views/app.jte` would be.
final class InertiaTestViews implements ViewEngine {

  @Override
  public boolean exists(String name) {
    return name.equals("app") || name.equals("shell");
  }

  @Override
  public String render(String name, Map<String, @Nullable Object> params) {
    InertiaRoot page = (InertiaRoot) params.get("page");
    if (page == null) {
      throw new IllegalStateException("the root view was rendered without a page");
    }
    return "<!DOCTYPE html><html data-view=\"" + name + "\" data-theme=\"" + page.data().get("theme")
        + "\" data-ssr=\"" + page.ssr() + "\" data-component=\"" + page.component()
        + "\"><head>\n" + page.head().value() + "\n</head><body>" + page.body().value()
        + "</body></html>";
  }
}
