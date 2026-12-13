package dev.seroni.lang;

import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Static facade forwarding to the active [Translator] (matching Laravel's `Lang::` / `__()`).
public final class Lang {

  private Lang() {}

  public static String get(String key) {
    return Translator.KEY.get().get(key);
  }

  public static String get(String key, Map<String, ?> replace) {
    return Translator.KEY.get().get(key, replace);
  }

  public static String get(String key, Map<String, ?> replace, @Nullable String locale) {
    return Translator.KEY.get().get(key, replace, locale);
  }

  public static String choice(String key, long count) {
    return Translator.KEY.get().choice(key, count, Map.of(), null);
  }

  public static String choice(String key, long count, Map<String, ?> replace) {
    return Translator.KEY.get().choice(key, count, replace, null);
  }

  public static String choice(
      String key, long count, Map<String, ?> replace, @Nullable String locale) {
    return Translator.KEY.get().choice(key, count, replace, locale);
  }

  public static boolean has(String key) {
    return Translator.KEY.get().has(key);
  }

  public static String locale() {
    return Translator.KEY.get().locale();
  }

  public static void withLocale(String locale, Runnable body) {
    Translator.KEY.get().withLocale(locale, body);
  }

  public static <T extends @Nullable Object> T withLocale(String locale, Callable<T> body)
      throws Exception {
    return Translator.KEY.get().withLocale(locale, body);
  }

  public static void addLines(String locale, Map<String, ?> entries) {
    Translator.KEY.get().addLines(locale, entries);
  }
}
