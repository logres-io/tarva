package io.belac.larajava.processor;

import java.util.List;
import javax.lang.model.element.TypeElement;

/// One component of an input record: its input name, its value type and its shape.
final class InputFieldSpec {

  /// The component's name (`publishedAt`).
  final String name;
  /// The input name (`published_at`).
  final String field;
  /// The constant holding the input name (`PUBLISHED_AT`).
  final String constant;
  /// The value type, or the item type of a list.
  final InputKind kind;
  /// A `List<…>`.
  final boolean list;
  /// A `Sometimes<…>`.
  final boolean sometimes;
  /// `@Nullable` (for a `Sometimes`, its type argument is).
  final boolean nullable;
  /// A primitive `long`, `int`, `double` or `boolean`.
  final boolean primitive;
  /// The enum or nested input record, or null.
  final TypeElement type;
  /// The enum's first constant, the placeholder of a missing value; or null.
  final String firstConstant;
  /// Ordered `@Transform` kinds (empty when none).
  final List<String> transforms;
  /// Target model column when `@Input(fills = ...)` is set and not skipped, else null.
  final String fillColumn;
  /// Fallback value from `@Default("...")` on `@QueryInput` components, else null.
  final String defaultValue;

  InputFieldSpec(
      String name,
      String field,
      InputKind kind,
      boolean list,
      boolean sometimes,
      boolean nullable,
      boolean primitive,
      TypeElement type,
      String firstConstant,
      List<String> transforms,
      String fillColumn,
      String defaultValue) {
    this.name = name;
    this.field = field;
    this.constant = constantName(field);
    this.kind = kind;
    this.list = list;
    this.sometimes = sometimes;
    this.nullable = nullable;
    this.primitive = primitive;
    this.type = type;
    this.firstConstant = firstConstant;
    this.transforms = List.copyOf(transforms);
    this.fillColumn = fillColumn;
    this.defaultValue = defaultValue;
  }

  /// The constant for an input name: upper case, with anything but letters, digits and `_`
  /// as `_` (`e-mail` → `E_MAIL`), and a leading `_` before a digit.
  static String constantName(String field) {
    StringBuilder sb = new StringBuilder(field.length() + 1);
    if (!field.isEmpty() && Character.isDigit(field.charAt(0))) {
      sb.append('_');
    }
    for (int i = 0; i < field.length(); i++) {
      char c = Character.toUpperCase(field.charAt(i));
      sb.append((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ? c : '_');
    }
    return sb.toString();
  }
}
