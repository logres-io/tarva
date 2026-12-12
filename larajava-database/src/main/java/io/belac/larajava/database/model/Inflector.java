package io.belac.larajava.database.model;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/// English inflection for table and column names: `BlogPost` → `blog_post` → `blog_posts`.
///
/// Regular rules plus common irregular and uncountable words, applied to the last `_` segment.
/// `larajava-processor` keeps a copy of this class, so compile-time defaults and run-time names
/// agree; a test checks both give the same answers.
public final class Inflector {

  private static final Map<String, String> IRREGULAR = Map.ofEntries(
      Map.entry("analysis", "analyses"),
      Map.entry("axis", "axes"),
      Map.entry("cactus", "cacti"),
      Map.entry("calf", "calves"),
      Map.entry("child", "children"),
      Map.entry("crisis", "crises"),
      Map.entry("criterion", "criteria"),
      Map.entry("echo", "echoes"),
      Map.entry("foot", "feet"),
      Map.entry("goose", "geese"),
      Map.entry("half", "halves"),
      Map.entry("hero", "heroes"),
      Map.entry("index", "indices"),
      Map.entry("knife", "knives"),
      Map.entry("leaf", "leaves"),
      Map.entry("life", "lives"),
      Map.entry("loaf", "loaves"),
      Map.entry("man", "men"),
      Map.entry("matrix", "matrices"),
      Map.entry("mouse", "mice"),
      Map.entry("movie", "movies"),
      Map.entry("ox", "oxen"),
      Map.entry("person", "people"),
      Map.entry("phenomenon", "phenomena"),
      Map.entry("potato", "potatoes"),
      Map.entry("quiz", "quizzes"),
      Map.entry("self", "selves"),
      Map.entry("shelf", "shelves"),
      Map.entry("thesis", "theses"),
      Map.entry("thief", "thieves"),
      Map.entry("tomato", "tomatoes"),
      Map.entry("tooth", "teeth"),
      Map.entry("vertex", "vertices"),
      Map.entry("wife", "wives"),
      Map.entry("wolf", "wolves"),
      Map.entry("woman", "women"));

  private static final Map<String, String> IRREGULAR_PLURAL = invert(IRREGULAR);

  private static final Set<String> UNCOUNTABLE = Set.of(
      "audio", "bison", "data", "deer", "equipment", "feedback", "fish", "information",
      "metadata", "money", "moose", "news", "police", "rice", "series", "sheep", "species",
      "traffic");

  /// Words ending in `us` whose plural is `uses`, so that the singular of `uses` is known.
  private static final Set<String> US_WORDS = Set.of(
      "bonus", "bus", "campus", "census", "chorus", "circus", "corpus", "status", "virus");

  private Inflector() {}

  /// `BlogPost` → `blog_post`, `userId` → `user_id`, `HTMLPage` → `html_page`.
  public static String snake(String name) {
    StringBuilder sb = new StringBuilder(name.length() + 4);
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (Character.isUpperCase(c)) {
        boolean afterLower = i > 0 && !Character.isUpperCase(name.charAt(i - 1));
        boolean beforeLower =
            i > 0 && i + 1 < name.length() && Character.isLowerCase(name.charAt(i + 1));
        if ((afterLower || beforeLower) && name.charAt(i - 1) != '_') {
          sb.append('_');
        }
        sb.append(Character.toLowerCase(c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  /// The plural of the last `_` segment: `blog_post` → `blog_posts`, `person` → `people`.
  public static String plural(String word) {
    int at = word.lastIndexOf('_') + 1;
    String last = word.substring(at);
    String lower = last.toLowerCase(Locale.ROOT);
    String result;
    if (lower.isEmpty() || UNCOUNTABLE.contains(lower) || IRREGULAR_PLURAL.containsKey(lower)) {
      result = lower;
    } else if (IRREGULAR.containsKey(lower)) {
      result = IRREGULAR.get(lower);
    } else if (lower.endsWith("y") && !isVowel(charFromEnd(lower, 2))) {
      result = lower.substring(0, lower.length() - 1) + "ies";
    } else if (lower.endsWith("s") || lower.endsWith("x") || lower.endsWith("z")
        || lower.endsWith("ch") || lower.endsWith("sh")) {
      result = lower + "es";
    } else {
      result = lower + "s";
    }
    return word.substring(0, at) + sameCase(last, result);
  }

  /// The singular of the last `_` segment, for common words: `categories` → `category`,
  /// `people` → `person`, `statuses` → `status`.
  public static String singular(String word) {
    int at = word.lastIndexOf('_') + 1;
    String last = word.substring(at);
    String lower = last.toLowerCase(Locale.ROOT);
    String result;
    if (lower.isEmpty() || UNCOUNTABLE.contains(lower) || IRREGULAR.containsKey(lower)) {
      result = lower;
    } else if (IRREGULAR_PLURAL.containsKey(lower)) {
      result = IRREGULAR_PLURAL.get(lower);
    } else if (lower.endsWith("ies") && lower.length() > 3) {
      result = lower.substring(0, lower.length() - 3) + "y";
    } else if (lower.endsWith("uses") && US_WORDS.contains(lower.substring(0, lower.length() - 2))) {
      result = lower.substring(0, lower.length() - 2);
    } else if (lower.endsWith("sses") || lower.endsWith("xes") || lower.endsWith("zzes")
        || lower.endsWith("ches") || lower.endsWith("shes")) {
      result = lower.substring(0, lower.length() - 2);
    } else if (lower.endsWith("s") && !lower.endsWith("ss") && !US_WORDS.contains(lower)) {
      result = lower.substring(0, lower.length() - 1);
    } else {
      result = lower;
    }
    return word.substring(0, at) + sameCase(last, result);
  }

  /// The default table of a record: `BlogPost` → `blog_posts`.
  public static String tableName(String recordSimpleName) {
    return plural(snake(recordSimpleName));
  }

  private static char charFromEnd(String s, int n) {
    return s.length() >= n ? s.charAt(s.length() - n) : 'a';
  }

  private static boolean isVowel(char c) {
    return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
  }

  /// `result` in the case of `original`: all capitals, a leading capital, or as is.
  private static String sameCase(String original, String result) {
    if (original.length() > 1 && original.equals(original.toUpperCase(Locale.ROOT))) {
      return result.toUpperCase(Locale.ROOT);
    }
    if (!original.isEmpty() && Character.isUpperCase(original.charAt(0))) {
      return Character.toUpperCase(result.charAt(0)) + result.substring(1);
    }
    return result;
  }

  private static Map<String, String> invert(Map<String, String> map) {
    Map<String, String> inverted = new HashMap<>();
    map.forEach((singular, plural) -> inverted.put(plural, singular));
    return Map.copyOf(inverted);
  }
}
