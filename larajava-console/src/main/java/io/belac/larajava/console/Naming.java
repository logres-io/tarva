package io.belac.larajava.console;

import java.time.InstantSource;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.lang.model.SourceVersion;

/// Identifier, table-name, and timestamp helpers for `make:*` commands.
final class Naming {

  private static final DateTimeFormatter MIGRATION_TS =
      DateTimeFormatter.ofPattern("yyyy_MM_dd_HHmmss", Locale.ROOT);

  private static final Map<String, String> IRREGULAR_PLURALS = Map.of(
      "person", "people",
      "child", "children",
      "man", "men",
      "woman", "women",
      "foot", "feet",
      "tooth", "teeth",
      "mouse", "mice",
      "goose", "geese",
      "index", "indices");

  private static final Set<String> UNCOUNTABLE = Set.of(
      "equipment", "information", "rice", "money", "species", "series", "fish", "sheep", "data");

  private Naming() {}

  /// Splits `raw` on `/` or `\` into optional lower-case subpackages plus a `StudlyCase` class name.
  static TargetName parseTarget(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("Name must not be blank.");
    }
    String normalized = raw.strip().replace('\\', '/');
    if (normalized.startsWith("/") || normalized.endsWith("/") || normalized.contains("..")) {
      throw new IllegalArgumentException("Invalid target name: " + raw);
    }
    String[] parts = normalized.split("/");
    List<String> subpackages = new ArrayList<>();
    for (int i = 0; i < parts.length - 1; i++) {
      String seg = parts[i].strip();
      if (seg.isEmpty()) {
        throw new IllegalArgumentException("Invalid target name: " + raw);
      }
      String pkg = snake(seg).replace("_", "");
      if (!SourceVersion.isIdentifier(pkg) || SourceVersion.isKeyword(pkg)) {
        throw new IllegalArgumentException("Invalid package segment: " + seg);
      }
      subpackages.add(pkg);
    }
    String lastSeg = parts[parts.length - 1].strip();
    if (lastSeg.isEmpty() || SourceVersion.isKeyword(lastSeg)) {
      throw new IllegalArgumentException("Invalid Java class name: " + raw);
    }
    String className = studly(lastSeg);
    if (className.isEmpty()
        || !SourceVersion.isIdentifier(className)
        || SourceVersion.isKeyword(className)) {
      throw new IllegalArgumentException("Invalid Java class name: " + raw);
    }
    return new TargetName(subpackages, className);
  }

  /// Converts `create_posts_table`, `post-item`, or `blogPost` to `CreatePostsTable`, `PostItem`,
  /// `BlogPost`.
  static String studly(String input) {
    StringBuilder out = new StringBuilder(input.length());
    boolean upperNext = true;
    for (int i = 0; i < input.length(); i++) {
      char c = input.charAt(i);
      if (c == '_' || c == '-' || c == ' ' || c == '.') {
        upperNext = true;
      } else if (upperNext) {
        out.append(Character.toUpperCase(c));
        upperNext = false;
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /// Converts `BlogPost` or `blog-post` to `blog_post`.
  static String snake(String input) {
    StringBuilder out = new StringBuilder(input.length() + 4);
    for (int i = 0; i < input.length(); i++) {
      char c = input.charAt(i);
      if (c == '-' || c == ' ' || c == '.') {
        if (!out.isEmpty() && out.charAt(out.length() - 1) != '_') {
          out.append('_');
        }
      } else if (Character.isUpperCase(c)) {
        if (i > 0 && !out.isEmpty() && out.charAt(out.length() - 1) != '_') {
          char prev = input.charAt(i - 1);
          boolean prevLowerOrDigit = Character.isLowerCase(prev) || Character.isDigit(prev);
          boolean nextLower =
              i + 1 < input.length() && Character.isLowerCase(input.charAt(i + 1));
          if (prevLowerOrDigit || nextLower) {
            out.append('_');
          }
        }
        out.append(Character.toLowerCase(c));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /// Converts `BlogPost` or `blog_post` to `blogPost`.
  static String camel(String input) {
    String s = studly(input);
    if (s.isEmpty()) {
      return s;
    }
    return Character.toLowerCase(s.charAt(0)) + s.substring(1);
  }

  /// Converts `BlogPost` or `blog_post` to `blog-post`.
  static String kebab(String input) {
    return snake(input).replace('_', '-');
  }

  /// Pragmatic English pluralizer for table names (e.g. `post` -> `posts`, `category` ->
  /// `categories`, `status` -> `statuses`).
  static String plural(String word) {
    if (word.isEmpty()) {
      return word;
    }
    String lower = word.toLowerCase(Locale.ROOT);
    if (UNCOUNTABLE.contains(lower)) {
      return lower;
    }
    int lastUnderscore = lower.lastIndexOf('_');
    if (lastUnderscore >= 0 && lastUnderscore + 1 < lower.length()) {
      String prefix = lower.substring(0, lastUnderscore + 1);
      String tail = lower.substring(lastUnderscore + 1);
      return prefix + pluralSingle(tail);
    }
    return pluralSingle(lower);
  }

  private static String pluralSingle(String lower) {
    if (UNCOUNTABLE.contains(lower)) {
      return lower;
    }
    String irregular = IRREGULAR_PLURALS.get(lower);
    if (irregular != null) {
      return irregular;
    }
    if (lower.endsWith("s")
        || lower.endsWith("x")
        || lower.endsWith("z")
        || lower.endsWith("ch")
        || lower.endsWith("sh")) {
      return lower + "es";
    }
    if (lower.endsWith("y") && lower.length() >= 2 && !isVowel(lower.charAt(lower.length() - 2))) {
      return lower.substring(0, lower.length() - 1) + "ies";
    }
    return lower + "s";
  }

  private static boolean isVowel(char c) {
    return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
  }

  /// Conventional database table name for a model class name (e.g. `BlogPost` -> `blog_posts`).
  static String tableName(String modelClassName) {
    return plural(snake(modelClassName));
  }

  /// Deterministic UTC timestamp prefix for migration ids (`yyyy_MM_dd_HHmmss`).
  static String migrationTimestamp(InstantSource clock) {
    return MIGRATION_TS.format(ZonedDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
  }
}
