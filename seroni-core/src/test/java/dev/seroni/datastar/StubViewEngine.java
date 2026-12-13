package dev.seroni.datastar;

import dev.seroni.view.ViewEngine;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class StubViewEngine implements ViewEngine {

  @Override
  public boolean exists(String name) {
    return "row".equals(name);
  }

  @Override
  public String render(String name, Map<String, @Nullable Object> params) {
    return "<tr id=\"row-" + params.get("id") + "\">ok</tr>";
  }
}
