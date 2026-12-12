package io.belac.larajava.head;

import io.belac.larajava.view.Html;
import java.util.ArrayList;
import java.util.List;

/// The tags of one head, in order. Each has a key that names it among the head's tags, the
/// element's name, and the rest of its markup from just after the name.
final class HeadTags {

  private final List<String> keys = new ArrayList<>(12);
  private final List<String> elements = new ArrayList<>(12);
  private final List<String> rests = new ArrayList<>(12);

  void add(String key, String element, String rest) {
    keys.add(key);
    elements.add(element);
    rests.add(rest);
  }

  /// The tags as one block of markup, a line each.
  Html render() {
    StringBuilder sb = new StringBuilder(256);
    for (int i = 0; i < keys.size(); i++) {
      sb.append('<').append(elements.get(i)).append(rests.get(i)).append('\n');
    }
    return Html.raw(sb.toString());
  }

  /// Each tag on its own, marked with a `data-inertia` key so Inertia's client can tell which
  /// tag to replace on the next visit. A key used twice gets its position added.
  List<String> keyed() {
    List<String> out = new ArrayList<>(keys.size());
    for (int i = 0; i < keys.size(); i++) {
      String key = keys.get(i);
      if (keys.indexOf(key) != i) {
        key = key + ":" + i;
      }
      out.add("<" + elements.get(i) + " data-inertia=\"" + Html.escape(key) + "\"" + rests.get(i));
    }
    return out;
  }
}
