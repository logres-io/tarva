package io.belac.larajava.validation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Applies [TransformKind] normalizations during generated `<Input>_` binding.
public final class Transforms {

  private Transforms() {}

  public static @Nullable String apply(@Nullable String value, TransformKind... kinds) {
    if (value == null) {
      return null;
    }
    String out = value;
    for (TransformKind kind : kinds) {
      out = switch (kind) {
        case LOWERCASE -> out.toLowerCase(Locale.ROOT);
        case UPPERCASE -> out.toUpperCase(Locale.ROOT);
        case TRIM -> out.strip();
        case SQUISH -> squish(out);
      };
    }
    return out;
  }

  public static Sometimes<String> applySometimes(
      Sometimes<String> value, TransformKind... kinds) {
    if (!value.present() || value.value() == null) {
      return value;
    }
    return Sometimes.of(apply(value.value(), kinds));
  }

  public static @Nullable List<String> applyList(
      @Nullable List<String> values, TransformKind... kinds) {
    if (values == null || values.isEmpty()) {
      return values;
    }
    List<String> out = new ArrayList<>(values.size());
    for (String item : values) {
      out.add(apply(item, kinds));
    }
    return Collections.unmodifiableList(out);
  }

  /// Transforms the raw [InputData] entry for `field` in place before validation rules run.
  public static InputData transformData(InputData data, String field, TransformKind... kinds) {
    InputData raw = data.get(field);
    if (raw == null || raw.isNull()) {
      return data;
    }
    if (raw.isString() && raw.text() != null) {
      String next = apply(raw.text(), kinds);
      return replaceField(data, field, InputData.string(next == null ? "" : next, field));
    }
    if (raw.isList()) {
      InputData[] items = new InputData[raw.size()];
      for (int i = 0; i < raw.size(); i++) {
        InputData item = raw.item(i);
        if (item != null && item.isString() && item.text() != null) {
          String next = apply(item.text(), kinds);
          items[i] = InputData.string(next == null ? "" : next, field);
        } else {
          items[i] = item == null ? InputData.NULL_VALUE : item;
        }
      }
      return replaceField(data, field, InputData.list(items, items.length));
    }
    return data;
  }

  private static InputData replaceField(InputData data, String field, InputData replacement) {
    List<String> keys = data.keys();
    String[] k = new String[keys.size()];
    InputData[] v = new InputData[keys.size()];
    for (int i = 0; i < keys.size(); i++) {
      String key = keys.get(i);
      k[i] = key;
      InputData existing = data.get(key);
      v[i] = key.equals(field) ? replacement : (existing == null ? InputData.NULL_VALUE : existing);
    }
    return InputData.object(k, v, keys.size());
  }

  private static String squish(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    boolean inSpace = true;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isWhitespace(c)) {
        if (!inSpace) {
          sb.append(' ');
          inSpace = true;
        }
      } else {
        sb.append(c);
        inSpace = false;
      }
    }
    int len = sb.length();
    if (len > 0 && sb.charAt(len - 1) == ' ') {
      sb.setLength(len - 1);
    }
    return sb.toString();
  }
}
