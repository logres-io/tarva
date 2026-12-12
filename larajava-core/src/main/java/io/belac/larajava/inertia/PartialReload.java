package io.belac.larajava.inertia;

import io.belac.larajava.ValueBased;
import java.util.List;

/// What a partial reload of the page asks for. An empty `only` asks for every prop.
@ValueBased
record PartialReload(List<String> only, List<String> except) {

  /// Whether the reload asks for the prop at `path`, or for a prop inside it.
  boolean wants(String path) {
    if (within(path, except)) {
      return false;
    }
    if (only.isEmpty() || within(path, only)) {
      return true;
    }
    for (int i = 0; i < only.size(); i++) {
      String asked = only.get(i);
      if (asked.length() > path.length() && asked.startsWith(path) && asked.charAt(path.length()) == '.') {
        return true;
      }
    }
    return false;
  }

  /// Whether the reload asks for the prop at `path`, or for a prop it is inside.
  boolean asksFor(String path) {
    return (only.isEmpty() || within(path, only)) && !within(path, except);
  }

  static boolean within(String path, List<String> parents) {
    for (int i = 0; i < parents.size(); i++) {
      String parent = parents.get(i);
      if (path.equals(parent)
          || (path.length() > parent.length() && path.startsWith(parent) && path.charAt(parent.length()) == '.')) {
        return true;
      }
    }
    return false;
  }
}
