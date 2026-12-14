package dev.seroni.lang;

import dev.seroni.config.Config;
import dev.seroni.foundation.BootContext;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.json.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Multi-locale message translator with placeholder substitution (`:name`, `:Name`, `:NAME`),
/// Laravel pipe pluralization (`{0} none|{1} one|[2,*] :count items`), fallback locales, and
/// `ScopedValue` per-request locale overrides. Bound via [Translator#KEY].
public final class Translator {

  public static final ServiceKey<Translator> KEY = ServiceKey.create("translator");
  public static final ScopedValue<String> CURRENT_LOCALE = ScopedValue.newInstance();

  private static final Pattern EXACT_RANGE = Pattern.compile("^\\{(-?\\d+)}\\s*(.*)$", Pattern.DOTALL);
  private static final Pattern BRACKET_RANGE =
      Pattern.compile("^\\[(-?\\d+|\\*),\\s*(-?\\d+|\\*)]\\s*(.*)$", Pattern.DOTALL);

  private final String defaultLocale;
  private final String fallbackLocale;
  private final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> lines =
      new ConcurrentHashMap<>();

  public Translator(String defaultLocale, String fallbackLocale) {
    this.defaultLocale = normalizeLocale(defaultLocale);
    this.fallbackLocale = normalizeLocale(fallbackLocale);
  }

  public static Translator boot(BootContext ctx) {
    Config cfg = ctx.config();
    String locale = cfg.string("app.locale", "en");
    String fallback = cfg.string("app.fallback_locale", "en");
    Translator translator = new Translator(locale, fallback);
    Path langDir = Path.of(cfg.string("app.lang_path", "resources/lang"));
    if (Files.isDirectory(langDir)) {
      translator.loadDirectory(langDir);
    }
    return translator;
  }

  public String defaultLocale() {
    return defaultLocale;
  }

  public String fallbackLocale() {
    return fallbackLocale;
  }

  /// Active locale for the current scope (`ScopedValue` override or configured default).
  public String locale() {
    return CURRENT_LOCALE.isBound() ? CURRENT_LOCALE.get() : defaultLocale;
  }

  public void withLocale(String locale, Runnable body) {
    ScopedValue.where(CURRENT_LOCALE, normalizeLocale(locale)).run(body);
  }

  public <T extends @Nullable Object> T withLocale(String locale, Callable<T> body)
      throws Exception {
    return ScopedValue.where(CURRENT_LOCALE, normalizeLocale(locale)).call(body::call);
  }

  /// Adds translation entries (flat or nested maps) for `locale`.
  public Translator addLines(String locale, Map<String, ?> entries) {
    ConcurrentHashMap<String, String> target =
        lines.computeIfAbsent(normalizeLocale(locale), k -> new ConcurrentHashMap<>());
    flatten("", entries, target);
    return this;
  }

  /// Loads a JSON translation file (`{"welcome": "Hello, :name"}`) into `locale`.
  @SuppressWarnings("unchecked")
  public Translator loadJsonFile(String locale, Path file) {
    try {
      byte[] bytes = Files.readAllBytes(file);
      Map<String, Object> parsed = Json.read(bytes, Map.class);
      addLines(locale, parsed);
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException("failed to load translation file " + file, e);
    }
  }

  /// Loads `<locale>.json` files and `<locale>/<group>.json` files from `langDir`.
  @SuppressWarnings("unchecked")
  public Translator loadDirectory(Path langDir) {
    if (!Files.isDirectory(langDir)) {
      return this;
    }
    try (Stream<Path> entries = Files.list(langDir)) {
      for (Path entry : entries.toList()) {
        String name = entry.getFileName().toString();
        if (Files.isRegularFile(entry) && name.endsWith(".json")) {
          String loc = name.substring(0, name.length() - 5);
          loadJsonFile(loc, entry);
        } else if (Files.isDirectory(entry)) {
          String loc = name;
          try (Stream<Path> groupFiles = Files.list(entry)) {
            for (Path gf : groupFiles.toList()) {
              String gname = gf.getFileName().toString();
              if (Files.isRegularFile(gf) && gname.endsWith(".json")) {
                String group = gname.substring(0, gname.length() - 5);
                Map<String, Object> parsed = Json.read(Files.readAllBytes(gf), Map.class);
                ConcurrentHashMap<String, String> target =
                    lines.computeIfAbsent(normalizeLocale(loc), k -> new ConcurrentHashMap<>());
                flatten(group, parsed, target);
              }
            }
          }
        }
      }
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException("failed to scan lang directory " + langDir, e);
    }
  }

  public boolean has(String key) {
    return has(key, null);
  }

  public boolean has(String key, @Nullable String locale) {
    return lookup(key, locale) != null;
  }

  public String get(String key) {
    return get(key, Map.of(), null);
  }

  public String get(String key, Map<String, ?> replace) {
    return get(key, replace, null);
  }

  public String get(String key, Map<String, ?> replace, @Nullable String locale) {
    String template = lookup(key, locale);
    if (template == null) {
      template = key;
    }
    return replacePlaceholders(template, replace);
  }

  /// Selects a pluralized form from pipe-separated segments (`"{0} none|{1} one|[2,*] :count"`
  /// or `"apple|apples"`) and substitutes `:count` plus any `replace` placeholders.
  public String choice(String key, long count, Map<String, ?> replace, @Nullable String locale) {
    String raw = lookup(key, locale);
    if (raw == null) {
      raw = key;
    }
    String selected = selectPluralSegment(raw, count);
    Map<String, Object> merged = new java.util.LinkedHashMap<>(replace.size() + 1);
    merged.put("count", count);
    replace.forEach(merged::put);
    return replacePlaceholders(selected, merged);
  }

  private @Nullable String lookup(String key, @Nullable String explicitLocale) {
    String loc = explicitLocale != null ? normalizeLocale(explicitLocale) : locale();
    String found = findInLocale(loc, key);
    if (found != null) {
      return found;
    }
    int dash = loc.indexOf('-');
    if (dash > 0) {
      found = findInLocale(loc.substring(0, dash), key);
      if (found != null) {
        return found;
      }
    }
    if (!loc.equals(fallbackLocale)) {
      return findInLocale(fallbackLocale, key);
    }
    return null;
  }

  private @Nullable String findInLocale(String locale, String key) {
    ConcurrentHashMap<String, String> map = lines.get(locale);
    return map == null ? null : map.get(key);
  }

  private static String selectPluralSegment(String raw, long count) {
    String[] parts = raw.split("\\|");
    // First pass: check explicit {n} or [min,max] conditions.
    for (String part : parts) {
      String trimmed = part.trim();
      Matcher exact = EXACT_RANGE.matcher(trimmed);
      if (exact.matches()) {
        if (Long.parseLong(exact.group(1)) == count) {
          return exact.group(2);
        }
        continue;
      }
      Matcher bracket = BRACKET_RANGE.matcher(trimmed);
      if (bracket.matches()) {
        String minStr = bracket.group(1);
        String maxStr = bracket.group(2);
        boolean aboveMin = "*".equals(minStr) || count >= Long.parseLong(minStr);
        boolean belowMax = "*".equals(maxStr) || count <= Long.parseLong(maxStr);
        if (aboveMin && belowMax) {
          return bracket.group(3);
        }
      }
    }
    // Fallback: standard 2-part singular|plural (count == 1 -> first, else last).
    if (parts.length == 1) {
      return stripCondition(parts[0].trim());
    }
    return stripCondition((count == 1 ? parts[0] : parts[parts.length - 1]).trim());
  }

  private static String stripCondition(String segment) {
    Matcher exact = EXACT_RANGE.matcher(segment);
    if (exact.matches()) {
      return exact.group(2);
    }
    Matcher bracket = BRACKET_RANGE.matcher(segment);
    if (bracket.matches()) {
      return bracket.group(3);
    }
    return segment;
  }

  private static String replacePlaceholders(String template, Map<String, ?> replace) {
    if (replace.isEmpty() || template.indexOf(':') < 0) {
      return template;
    }
    String result = template;
    for (Map.Entry<String, ?> entry : replace.entrySet()) {
      String key = entry.getKey();
      String val = String.valueOf(entry.getValue());
      result = result.replace(":" + key, val);
      if (!key.isEmpty()) {
        String capitalized =
            Character.toUpperCase(key.charAt(0)) + key.substring(1);
        String capVal =
            val.isEmpty() ? val : Character.toUpperCase(val.charAt(0)) + val.substring(1);
        result = result.replace(":" + capitalized, capVal);
        result = result.replace(":" + key.toUpperCase(Locale.ROOT), val.toUpperCase(Locale.ROOT));
      }
    }
    return result;
  }

  private static void flatten(String prefix, Map<?, ?> map, ConcurrentHashMap<String, String> out) {
    for (Map.Entry<?, ?> entry : map.entrySet()) {
      String key = String.valueOf(entry.getKey());
      String full = prefix.isEmpty() ? key : prefix + "." + key;
      Object value = entry.getValue();
      if (value instanceof Map<?, ?> nested) {
        flatten(full, nested, out);
      } else if (value != null) {
        out.put(full, String.valueOf(value));
      }
    }
  }

  static String normalizeLocale(String locale) {
    return locale.trim().replace('_', '-').toLowerCase(Locale.ROOT);
  }
}
