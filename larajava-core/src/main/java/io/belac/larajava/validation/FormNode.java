package io.belac.larajava.validation;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A mutable object or list while a form body is parsed; [#build] freezes it into
/// [InputData]. Each value is a `String` or a nested `FormNode`.
final class FormNode {

  private final boolean list;
  private final List<String> keys = new ArrayList<>(4);
  private final List<Object> values = new ArrayList<>(4);

  FormNode(boolean list) {
    this.list = list;
  }

  /// The node under `key`, made (as a list or an object) when there is none yet. An empty key
  /// (`tags[]`) always makes a new item.
  FormNode node(String key, boolean asList) {
    int i = key.isEmpty() ? -1 : keys.indexOf(key);
    if (i >= 0 && values.get(i) instanceof FormNode node) {
      return node;
    }
    FormNode node = new FormNode(asList);
    if (i >= 0) {
      values.set(i, node);
    } else {
      add(key, node);
    }
    return node;
  }

  /// Sets `key` to a value; an empty key appends.
  void put(String key, String value) {
    int i = key.isEmpty() ? -1 : keys.indexOf(key);
    if (i >= 0) {
      values.set(i, value);
    } else {
      add(key, value);
    }
  }

  private void add(String key, Object value) {
    keys.add(key.isEmpty() ? "[" + keys.size() + "]" : key);
    values.add(value);
  }

  /// The frozen tree; `name` is this node's own field name, for the items of a list.
  InputData build(@Nullable String name) {
    int n = values.size();
    InputData[] out = new InputData[n];
    for (int i = 0; i < n; i++) {
      String key = list ? name : keys.get(i);
      out[i] = values.get(i) instanceof FormNode node
          ? node.build(key)
          : InputData.string((String) values.get(i), key);
    }
    return list ? InputData.list(out, n) : InputData.object(keys.toArray(new String[0]), out, n);
  }
}
