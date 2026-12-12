package io.belac.larajava.validation;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Parses form encoding with PHP's bracket names into [InputData]: `tags[]=x` appends to a
/// list, `items[0][qty]=2` nests, `author[name]=Ada` makes an object. A plain name sent twice
/// keeps the last value, as PHP does. List indices give items their order of first appearance;
/// gaps are not kept.
final class FormParser {

  private FormParser() {}

  /// The fields of `first` with those of `second` over them (either may be null).
  static InputData parse(@Nullable String first, @Nullable String second) {
    FormNode root = new FormNode(false);
    read(root, first);
    read(root, second);
    return root.build(null);
  }

  private static void read(FormNode root, @Nullable String raw) {
    if (raw == null || raw.isEmpty()) {
      return;
    }
    int start = 0;
    while (start <= raw.length()) {
      int amp = raw.indexOf('&', start);
      int end = amp < 0 ? raw.length() : amp;
      if (end > start) {
        int eq = raw.indexOf('=', start);
        boolean hasValue = eq >= 0 && eq < end;
        String name = decode(raw.substring(start, hasValue ? eq : end));
        String value = hasValue ? decode(raw.substring(eq + 1, end)) : "";
        if (!name.isEmpty()) {
          put(root, name, value);
        }
      }
      if (amp < 0) {
        break;
      }
      start = amp + 1;
    }
  }

  /// Puts one pair, following the brackets of its name.
  private static void put(FormNode root, String name, String value) {
    List<String> segments = segments(name);
    if (segments == null) {
      root.put(name, value);
      return;
    }
    FormNode node = root;
    String key = name.substring(0, name.indexOf('['));
    for (String segment : segments) {
      node = node.node(key, segment.isEmpty() || InputData.index(segment) >= 0);
      key = segment;
    }
    node.put(key, value);
  }

  /// The bracketed segments of `a[b][]`: `["b", ""]`; null when the name has none or is not
  /// well formed (then it is a plain name).
  private static @Nullable List<String> segments(String name) {
    int open = name.indexOf('[');
    if (open <= 0 || name.charAt(name.length() - 1) != ']') {
      return null;
    }
    List<String> out = new ArrayList<>(2);
    int at = open;
    while (at < name.length()) {
      if (name.charAt(at) != '[') {
        return null;
      }
      int close = name.indexOf(']', at);
      if (close < 0) {
        return null;
      }
      out.add(name.substring(at + 1, close));
      at = close + 1;
    }
    return out;
  }

  private static String decode(String s) {
    if (s.indexOf('%') < 0 && s.indexOf('+') < 0) {
      return s;
    }
    try {
      return URLDecoder.decode(s, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return s;
    }
  }
}
