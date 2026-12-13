package io.belac.larajava.routing;

import io.belac.larajava.http.UrlCodec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// A route's path, compiled once: each segment is either literal text or a `{name}` parameter
/// with an optional constraint. A segment is one or the other; `file-{id}.json` is not
/// supported.
final class PathPattern {

  private static final Pattern PARAM_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  private final String source;
  private final @Nullable String[] literals;
  private final @Nullable String[] names;
  private final @Nullable Pattern[] constraints;
  private final String[] paramNames;
  private final boolean isStatic;

  private PathPattern(
      String source,
      @Nullable String[] literals,
      @Nullable String[] names,
      @Nullable Pattern[] constraints) {
    this.source = source;
    this.literals = literals;
    this.names = names;
    this.constraints = constraints;
    List<String> params = new ArrayList<>();
    for (String n : names) {
      if (n != null) {
        params.add(n);
      }
    }
    this.paramNames = params.toArray(String[]::new);
    this.isStatic = params.isEmpty();
  }

  static PathPattern parse(String uri, Map<String, Pattern> constraintsByName) {
    String normalized = normalize(uri);
    String[] parts = segments(normalized);
    @Nullable String[] literals = new String[parts.length];
    @Nullable String[] names = new String[parts.length];
    @Nullable Pattern[] constraints = new Pattern[parts.length];
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < parts.length; i++) {
      String part = parts[i];
      if (part.startsWith("{") && part.endsWith("}")) {
        String name = part.substring(1, part.length() - 1);
        if (!PARAM_NAME.matcher(name).matches()) {
          throw new IllegalArgumentException("bad parameter {" + name + "} in " + uri);
        }
        if (!seen.add(name)) {
          throw new IllegalArgumentException("parameter {" + name + "} appears twice in " + uri);
        }
        names[i] = name;
        constraints[i] = constraintsByName.get(name);
      } else if (part.indexOf('{') >= 0 || part.indexOf('}') >= 0) {
        throw new IllegalArgumentException(
            "a segment is either text or one {parameter}: '" + part + "' in " + uri);
      } else {
        literals[i] = part;
      }
    }
    for (String constrained : constraintsByName.keySet()) {
      if (!seen.contains(constrained)) {
        throw new IllegalArgumentException(
            "where(\"" + constrained + "\") names no parameter of " + uri);
      }
    }
    return new PathPattern(normalized, literals, names, constraints);
  }

  /// `/a/b`: one leading slash, no trailing slash, and `/` for the root.
  static String normalize(String path) {
    String p = path.startsWith("/") ? path : "/" + path;
    while (p.length() > 1 && p.endsWith("/")) {
      p = p.substring(0, p.length() - 1);
    }
    return p;
  }

  /// Joins a group prefix and a path.
  static String join(String prefix, String path) {
    if (prefix.isEmpty()) {
      return path.isEmpty() ? "" : normalize(path);
    }
    String p = normalize(path);
    return p.equals("/") ? normalize(prefix) : normalize(prefix) + p;
  }

  /// The segments of a normalized path; none for `/`.
  static String[] segments(String normalized) {
    if (normalized.equals("/")) {
      return new String[0];
    }
    return normalized.substring(1).split("/", -1);
  }

  String source() {
    return source;
  }

  boolean isStatic() {
    return isStatic;
  }

  List<String> parameterNames() {
    return List.of(paramNames);
  }

  /// The path with every parameter blanked, so `/a/{x}` and `/a/{y}` compare equal.
  String shape() {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < names.length; i++) {
      sb.append('/').append(names[i] != null ? "{}" : literals[i]);
    }
    return sb.isEmpty() ? "/" : sb.toString();
  }

  List<String> paramNames() {
    return List.of(paramNames);
  }

  /// Matches a normalized path against this pattern without splitting it.
  ///
  /// Returns the decoded parameter values in pattern order, or null when the path does not
  /// match. Literal segments are compared in place; only parameter values become new strings.
  @Nullable String @Nullable [] match(String path) {
    int count = names.length;
    int length = path.length();
    @Nullable String[] values = null;
    int pos = 1;
    int param = 0;
    for (int i = 0; i < count; i++) {
      if (pos > length) {
        return null;
      }
      int slash = path.indexOf('/', pos);
      int end = slash < 0 ? length : slash;
      boolean last = i == count - 1;
      if (last != (end == length)) {
        return null;
      }
      String literal = literals[i];
      if (literal != null) {
        if (end - pos != literal.length() || !path.regionMatches(pos, literal, 0, literal.length())) {
          return null;
        }
      } else {
        if (end == pos) {
          return null;
        }
        String value = UrlCodec.decodeSegment(path.substring(pos, end));
        Pattern c = constraints[i];
        if (value == null || value.isEmpty() || (c != null && !c.matcher(value).matches())) {
          return null;
        }
        if (values == null) {
          values = new String[paramNames.length];
        }
        values[param++] = value;
      }
      pos = end + 1;
    }
    return values;
  }

  /// The parameter names in order, shared with every match of this pattern.
  String[] paramNameArray() {
    return paramNames;
  }

  /// The path with parameters filled in and encoded.
  String expand(Map<String, String> values, String routeName) {
    if (isStatic) {
      return source;
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < names.length; i++) {
      sb.append('/');
      String name = names[i];
      if (name == null) {
        sb.append(literals[i]);
        continue;
      }
      String value = values.get(name);
      if (value == null || value.isEmpty()) {
        throw new IllegalArgumentException(
            "route '" + routeName + "' needs a value for {" + name + "}");
      }
      Pattern c = constraints[i];
      if (c != null && !c.matcher(value).matches()) {
        throw new IllegalArgumentException(
            "route '" + routeName + "': '" + value + "' does not fit {" + name + "}");
      }
      sb.append(UrlCodec.encodeSegment(value));
    }
    return sb.toString();
  }
}
