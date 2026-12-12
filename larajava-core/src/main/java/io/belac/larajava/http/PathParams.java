package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// The parameters a route matched, such as `post` in `/posts/{post}`.
///
/// Two parallel arrays: the names are shared with the route and never copied, so a match costs
/// one small array of values. Lookups are linear, which beats hashing at the sizes routes have.
@ValueBased
public final class PathParams {

  private static final String[] NO_STRINGS = new String[0];
  private static final PathParams NONE = new PathParams(NO_STRINGS, NO_STRINGS);

  private final String[] names;
  private final String[] values;

  private PathParams(String[] names, String[] values) {
    this.names = names;
    this.values = values;
  }

  public static PathParams none() {
    return NONE;
  }

  /// Parameters from parallel arrays. The arrays are kept, not copied: do not change them.
  public static PathParams of(String[] names, String[] values) {
    if (names.length != values.length) {
      throw new IllegalArgumentException("names and values differ in length");
    }
    return names.length == 0 ? NONE : new PathParams(names, values);
  }

  /// The decoded value of a parameter, or null when the route has none of that name.
  public @Nullable String get(String name) {
    for (int i = 0; i < names.length; i++) {
      if (names[i].equals(name)) {
        return values[i];
      }
    }
    return null;
  }

  public int size() {
    return names.length;
  }

  public boolean isEmpty() {
    return names.length == 0;
  }

  /// A copy as a map, in route order. Allocates; prefer [#get(String)] on hot paths.
  public Map<String, String> asMap() {
    Map<String, String> out = new LinkedHashMap<>(names.length * 2);
    for (int i = 0; i < names.length; i++) {
      out.put(names[i], values[i]);
    }
    return out;
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof PathParams p && asMap().equals(p.asMap());
  }

  @Override
  public int hashCode() {
    return asMap().hashCode();
  }

  @Override
  public String toString() {
    return asMap().toString();
  }
}
