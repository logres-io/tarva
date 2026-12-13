package io.belac.larajava.validation;

import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Request input as one small immutable tree: objects, lists, strings, numbers, booleans and
/// nulls, from a JSON body, a form body (`a=1&tags[]=x&items[0][qty]=2`) or a query string.
///
/// Presence is kept: [#get] returns null for an absent key and a null node ([#isNull]) for a
/// key sent as null. Strings are trimmed and an empty string becomes null, as Laravel's
/// `TrimStrings` and `ConvertEmptyStringsToNull` middleware do; `password`,
/// `password_confirmation` and `current_password` are not trimmed. Numbers and booleans keep
/// their text (`"12"`, `"1.50"`, `"true"`), so nothing is converted until a binder asks.
///
/// An object is two arrays scanned linearly, like [io.belac.larajava.http.Headers]: cheaper
/// than a map at the sizes forms have.
public final class InputData {

  private static final byte NULL = 0;
  private static final byte STRING = 1;
  private static final byte NUMBER = 2;
  private static final byte BOOLEAN = 3;
  private static final byte OBJECT = 4;
  private static final byte LIST = 5;

  private static final String[] NO_KEYS = new String[0];
  private static final InputData[] NO_VALUES = new InputData[0];

  static final InputData NULL_VALUE = new InputData(NULL, null, NO_KEYS, NO_VALUES, 0);
  static final InputData TRUE = new InputData(BOOLEAN, "true", NO_KEYS, NO_VALUES, 0);
  static final InputData FALSE = new InputData(BOOLEAN, "false", NO_KEYS, NO_VALUES, 0);
  private static final InputData EMPTY = new InputData(OBJECT, null, NO_KEYS, NO_VALUES, 0);

  private final byte kind;
  private final @Nullable String text;
  private final String[] keys;
  private final InputData[] values;
  private final int size;

  private InputData(byte kind, @Nullable String text, String[] keys, InputData[] values, int size) {
    this.kind = kind;
    this.text = text;
    this.keys = keys;
    this.values = values;
    this.size = size;
  }

  // ---- Building ---------------------------------------------------------------------------

  /// An object with no fields.
  public static InputData empty() {
    return EMPTY;
  }

  /// The input of a request: a JSON body when the `Content-Type` is JSON, otherwise a form
  /// body; for `GET` and `HEAD` the body is merged over the query string. Other bodies (such
  /// as multipart) are not read. Malformed JSON answers 400.
  public static InputData of(Request request) {
    String query = request.method() == Method.GET || request.method() == Method.HEAD
        ? request.rawQuery()
        : null;
    byte[] body = request.body();
    if (body.length > 0 && request.isJson()) {
      InputData json = JsonInput.parse(body);
      return query == null ? json : query(query).mergedWith(json);
    }
    if (body.length > 0 && request.isMultipart()) {
      Map<String, List<String>> fields = request.multipartFields();
      if (fields.isEmpty()) {
        return query == null ? EMPTY : query(query);
      }
      java.util.Map<String, Object> flat = new java.util.LinkedHashMap<>(fields.size() * 2);
      for (Map.Entry<String, List<String>> e : fields.entrySet()) {
        List<String> vals = e.getValue();
        flat.put(e.getKey(), vals.size() == 1 ? vals.getFirst() : vals);
      }
      InputData mp = of(flat);
      return query == null ? mp : query(query).mergedWith(mp);
    }
    String form = body.length > 0 && isForm(request.header("Content-Type"))
        ? request.text()
        : null;
    return query == null && form == null ? EMPTY : FormParser.parse(query, form);
  }

  /// A JSON body, which must be an object (an empty body is an empty object). Answers 400
  /// when it is malformed.
  public static InputData json(byte[] body) {
    if (body.length == 0) {
      return EMPTY;
    }
    return JsonInput.parse(body);
  }

  /// A form-encoded body: `a=1&tags[]=x&items[0][qty]=2&author[name]=Ada`.
  public static InputData form(String body) {
    return FormParser.parse(null, body);
  }

  /// A query string, read as a form body.
  public static InputData query(@Nullable String rawQuery) {
    return rawQuery == null || rawQuery.isEmpty() ? EMPTY : FormParser.parse(rawQuery, null);
  }

  /// Plain Java values as input, for tests and for input that comes from elsewhere: maps are
  /// objects, collections are lists, numbers and booleans keep their kind, strings are trimmed.
  public static InputData of(Map<String, ?> values) {
    return fromJava(values, null);
  }

  private static InputData fromJava(@Nullable Object value, @Nullable String key) {
    return switch (value) {
      case null -> NULL_VALUE;
      case String s -> string(s, key);
      case Boolean b -> b ? TRUE : FALSE;
      case BigDecimal d -> number(d.toPlainString());
      case Number n -> number(n.toString());
      case Map<?, ?> map -> {
        String[] k = new String[map.size()];
        InputData[] v = new InputData[map.size()];
        int i = 0;
        for (Map.Entry<?, ?> e : map.entrySet()) {
          k[i] = String.valueOf(e.getKey());
          v[i] = fromJava(e.getValue(), k[i]);
          i++;
        }
        yield object(k, v, i);
      }
      case Collection<?> list -> {
        InputData[] items = new InputData[list.size()];
        int i = 0;
        for (Object item : list) {
          items[i++] = fromJava(item, key);
        }
        yield list(items, i);
      }
      default -> string(value.toString(), key);
    };
  }

  /// A string as received: trimmed unless `key` is a password field, and null when empty.
  static InputData string(String raw, @Nullable String key) {
    String s = isPasswordKey(key) ? raw : raw.strip();
    return s.isEmpty() ? NULL_VALUE : new InputData(STRING, s, NO_KEYS, NO_VALUES, 0);
  }

  static InputData number(String text) {
    return new InputData(NUMBER, text, NO_KEYS, NO_VALUES, 0);
  }

  /// An object of the first `size` keys and values; the arrays are kept, not copied.
  static InputData object(String[] keys, InputData[] values, int size) {
    return size == 0 ? EMPTY : new InputData(OBJECT, null, keys, values, size);
  }

  /// A list of the first `size` items; the array is kept, not copied.
  static InputData list(InputData[] items, int size) {
    return new InputData(LIST, null, NO_KEYS, items, size);
  }

  private static boolean isPasswordKey(@Nullable String key) {
    return key != null && (key.equals("password") || key.equals("password_confirmation")
        || key.equals("current_password"));
  }

  private static boolean isForm(@Nullable String contentType) {
    return contentType != null && contentType.toLowerCase(Locale.ROOT)
        .startsWith("application/x-www-form-urlencoded");
  }

  /// This object with the fields of the object `over` replacing or added to its own.
  private InputData mergedWith(InputData over) {
    String[] k = new String[size + over.size];
    InputData[] v = new InputData[size + over.size];
    int n = 0;
    for (int i = 0; i < size; i++) {
      if (!over.has(keys[i])) {
        k[n] = keys[i];
        v[n++] = values[i];
      }
    }
    System.arraycopy(over.keys, 0, k, n, over.size);
    System.arraycopy(over.values, 0, v, n, over.size);
    return object(k, v, n + over.size);
  }

  // ---- Reading ----------------------------------------------------------------------------

  /// Sent as null (or as an empty string).
  public boolean isNull() {
    return kind == NULL;
  }

  /// A string, trimmed and never empty.
  public boolean isString() {
    return kind == STRING;
  }

  /// A JSON number. Form values are strings, even when they look like numbers.
  public boolean isNumber() {
    return kind == NUMBER;
  }

  /// A JSON `true` or `false`.
  public boolean isBoolean() {
    return kind == BOOLEAN;
  }

  /// A JSON object or a bracketed form group (`author[name]`).
  public boolean isObject() {
    return kind == OBJECT;
  }

  /// A JSON array or a form list (`tags[]`, `items[0]`).
  public boolean isList() {
    return kind == LIST;
  }

  /// A string, number or boolean.
  public boolean isScalar() {
    return kind == STRING || kind == NUMBER || kind == BOOLEAN;
  }

  /// Empty as Laravel's `required` sees it: null, or a list or object with nothing in it.
  /// (Strings are never empty: an empty string arrives as null.)
  public boolean isEmpty() {
    return kind == NULL || ((kind == OBJECT || kind == LIST) && size == 0);
  }

  /// The text of a scalar (`"Ada"`, `"12"`, `"true"`); null for null, objects and lists.
  public @Nullable String text() {
    return text;
  }

  /// The number of fields of an object or items of a list; 0 for anything else.
  public int size() {
    return size;
  }

  /// Whether this object has the field, even as null.
  public boolean has(String key) {
    return get(key) != null;
  }

  /// A field of this object, or null when absent (or when this is not an object). When a key
  /// was sent twice, the last one wins.
  public @Nullable InputData get(String key) {
    if (kind != OBJECT) {
      return null;
    }
    for (int i = size - 1; i >= 0; i--) {
      if (keys[i].equals(key)) {
        return values[i];
      }
    }
    return null;
  }

  /// An item of this list, or null when out of range (or when this is not a list).
  public @Nullable InputData item(int index) {
    return kind == LIST && index >= 0 && index < size ? values[index] : null;
  }

  /// The child named `segment`: a field of an object, or an item of a list by its index.
  public @Nullable InputData child(String segment) {
    if (kind == LIST) {
      int index = index(segment);
      return index < 0 ? null : item(index);
    }
    return get(segment);
  }

  /// The value at a dotted path (`author.name`, `items.0.quantity`), or null when absent.
  public @Nullable InputData at(String path) {
    InputData node = this;
    int start = 0;
    while (node != null) {
      int dot = path.indexOf('.', start);
      if (dot < 0) {
        return node.child(start == 0 ? path : path.substring(start));
      }
      node = node.child(path.substring(start, dot));
      start = dot + 1;
    }
    return null;
  }

  /// The field names of an object, in order; empty for anything else.
  public List<String> keys() {
    List<String> out = new ArrayList<>(size);
    for (int i = 0; i < size && kind == OBJECT; i++) {
      out.add(keys[i]);
    }
    return out;
  }

  /// Whether two values are the same scalar (same kind of value and same text).
  boolean sameScalar(InputData other) {
    return isScalar() && other.isScalar() && text != null && text.equals(other.text);
  }

  /// A list index, or -1 when `segment` is not one.
  static int index(String segment) {
    if (segment.isEmpty() || segment.length() > 9) {
      return -1;
    }
    int n = 0;
    for (int i = 0; i < segment.length(); i++) {
      char c = segment.charAt(i);
      if (c < '0' || c > '9') {
        return -1;
      }
      n = n * 10 + (c - '0');
    }
    return n;
  }

  /// The shape without the values (`{title, tags[2]}`), so it is safe to log.
  @Override
  public String toString() {
    return switch (kind) {
      case NULL -> "null";
      case STRING -> "string";
      case NUMBER -> "number";
      case BOOLEAN -> "boolean";
      case LIST -> "list[" + size + "]";
      default -> "{" + String.join(", ", keys()) + "}";
    };
  }
}
