package io.belac.larajava.validation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Validation messages by field, in order: `title` → `["The title field is required."]`.
/// Nested fields use dotted keys (`author.name`, `items.0.quantity`, `tags.1`).
///
/// Nothing is allocated until the first message arrives, so a valid input costs one empty
/// object. Filled while binding and validating, then read; not for use by several threads.
public final class ValidationErrors {

  /// Ignores everything: for building a placeholder that is never shown.
  static final ValidationErrors DISCARD = new ValidationErrors(true);

  private final boolean discard;
  private @Nullable Map<String, List<String>> byField;
  private int count;
  /// Keys of non-nullable fields that were absent or null while binding.
  private @Nullable List<String> missing;

  /// No messages yet.
  public ValidationErrors() {
    this(false);
  }

  private ValidationErrors(boolean discard) {
    this.discard = discard;
  }

  /// Adds a message for a field.
  public void add(String field, String message) {
    if (discard) {
      return;
    }
    Map<String, List<String>> map = byField;
    if (map == null) {
      map = new LinkedHashMap<>();
      byField = map;
    }
    map.computeIfAbsent(field, k -> new ArrayList<>(1)).add(message);
    count++;
  }

  /// Whether there is no message.
  public boolean isEmpty() {
    return count == 0;
  }

  /// The number of messages (not fields).
  public int count() {
    return count;
  }

  /// Whether a field has a message.
  public boolean has(String field) {
    Map<String, List<String>> map = byField;
    return map != null && map.containsKey(field);
  }

  /// The first message of all, or null when there is none.
  public @Nullable String first() {
    Map<String, List<String>> map = byField;
    return map == null || map.isEmpty() ? null : map.values().iterator().next().getFirst();
  }

  /// The first message of a field, or null.
  public @Nullable String first(String field) {
    List<String> messages = get(field);
    return messages.isEmpty() ? null : messages.getFirst();
  }

  /// The messages of a field; empty when it has none.
  public List<String> get(String field) {
    Map<String, List<String>> map = byField;
    List<String> messages = map == null ? null : map.get(field);
    return messages == null ? List.of() : Collections.unmodifiableList(messages);
  }

  /// Every field and its messages, in order. A read-only view.
  public Map<String, List<String>> asMap() {
    Map<String, List<String>> map = byField;
    return map == null ? Map.of() : Collections.unmodifiableMap(map);
  }

  /// Records that a non-nullable field was absent or null while binding.
  void markMissing(String key) {
    if (discard) {
      return;
    }
    List<String> m = missing;
    if (m == null) {
      m = new ArrayList<>(2);
      missing = m;
    }
    m.add(key);
  }

  /// Reports `The x field is required.` for each missing field the rules said nothing about.
  void reportMissing() {
    List<String> m = missing;
    if (m == null) {
      return;
    }
    for (String key : m) {
      if (!has(key)) {
        add(key, Messages.format(Messages.REQUIRED, key));
      }
    }
  }

  /// The same messages ordered by the input's fields: each field's own key and the keys below
  /// it (`items`, `items.0.sku`, `items.1.sku`), in the order of `fields`, list items by
  /// index; then any other key.
  ValidationErrors inOrderOf(List<InputField> fields) {
    Map<String, List<String>> map = byField;
    if (map == null || map.size() < 2) {
      return this;
    }
    Map<String, List<String>> ordered = new LinkedHashMap<>();
    List<String> group = new ArrayList<>();
    for (InputField field : fields) {
      String name = field.name();
      group.clear();
      for (String key : map.keySet()) {
        if (key.startsWith(name)
            && (key.length() == name.length() || key.charAt(name.length()) == '.')) {
          group.add(key);
        }
      }
      group.sort(ValidationErrors::byIndices);
      for (String key : group) {
        ordered.putIfAbsent(key, map.get(key));
      }
    }
    for (Map.Entry<String, List<String>> e : map.entrySet()) {
      ordered.putIfAbsent(e.getKey(), e.getValue());
    }
    byField = ordered;
    return this;
  }

  /// Compares the list indices in two keys (`items.0.sku` before `items.1.sku`; `items` before
  /// both); keys with the same indices compare equal, so a stable sort keeps their order.
  private static int byIndices(String a, String b) {
    int i = 0;
    int j = 0;
    while (true) {
      int x = nextIndex(a, i);
      int y = nextIndex(b, j);
      if (x < 0 || y < 0) {
        return Boolean.compare(x >= 0, y >= 0);
      }
      int c = Integer.compare(InputData.index(segment(a, x)), InputData.index(segment(b, y)));
      if (c != 0) {
        return c;
      }
      i = x + 1;
      j = y + 1;
    }
  }

  /// The start of the next all-digit segment of `key` at or after `from`, or -1.
  private static int nextIndex(String key, int from) {
    int start = from;
    while (start < key.length()) {
      int dot = key.indexOf('.', start);
      int end = dot < 0 ? key.length() : dot;
      if (start > 0 && key.charAt(start - 1) == '.'
          && InputData.index(key.substring(start, end)) >= 0) {
        return start;
      }
      if (dot < 0) {
        return -1;
      }
      start = dot + 1;
    }
    return -1;
  }

  private static String segment(String key, int start) {
    int dot = key.indexOf('.', start);
    return key.substring(start, dot < 0 ? key.length() : dot);
  }

  @Override
  public String toString() {
    return asMap().toString();
  }
}
