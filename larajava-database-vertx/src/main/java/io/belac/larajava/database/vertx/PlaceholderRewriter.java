package io.belac.larajava.database.vertx;

import java.util.concurrent.ConcurrentHashMap;

/// Converts JDBC-style `?` placeholders into PostgreSQL positional `$1, $2, ...` placeholders while
/// ignoring `?` inside string literals (`'...'`), quoted identifiers (`"..."`), line comments
/// (`-- ...`), block comments (`/* ... */`), and PostgreSQL dollar-quoted strings (`$$...$$` or
/// `$tag$...$tag$`).
///
/// Rewritten statements are cached in a bounded map so repeated queries allocate nothing.
final class PlaceholderRewriter {

  private static final int MAX_CACHE_ENTRIES = 1_024;
  private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>(256);

  private PlaceholderRewriter() {}

  /// Rewrites `?` placeholders in `sql` to `$1, $2, ...` for PostgreSQL.
  static String toPostgres(String sql) {
    if (sql.indexOf('?') < 0) {
      return sql;
    }
    String cached = CACHE.get(sql);
    if (cached != null) {
      return cached;
    }
    String rewritten = rewrite(sql);
    if (CACHE.size() >= MAX_CACHE_ENTRIES) {
      CACHE.clear();
    }
    CACHE.put(sql, rewritten);
    return rewritten;
  }

  static String rewrite(String sql) {
    int len = sql.length();
    StringBuilder out = new StringBuilder(len + 16);
    int param = 0;
    int i = 0;
    while (i < len) {
      char c = sql.charAt(i);
      if (c == '\'') {
        i = copyQuoted(sql, i, '\'', out);
      } else if (c == '"') {
        i = copyQuoted(sql, i, '"', out);
      } else if (c == '-' && i + 1 < len && sql.charAt(i + 1) == '-') {
        int end = sql.indexOf('\n', i + 2);
        if (end < 0) {
          out.append(sql, i, len);
          break;
        }
        out.append(sql, i, end + 1);
        i = end + 1;
      } else if (c == '/' && i + 1 < len && sql.charAt(i + 1) == '*') {
        int end = sql.indexOf("*/", i + 2);
        if (end < 0) {
          out.append(sql, i, len);
          break;
        }
        out.append(sql, i, end + 2);
        i = end + 2;
      } else if (c == '$') {
        int tagEnd = dollarTagEnd(sql, i);
        if (tagEnd > i) {
          String tag = sql.substring(i, tagEnd + 1);
          int close = sql.indexOf(tag, tagEnd + 1);
          if (close < 0) {
            out.append(sql, i, len);
            break;
          }
          int after = close + tag.length();
          out.append(sql, i, after);
          i = after;
        } else {
          out.append(c);
          i++;
        }
      } else if (c == '?') {
        param++;
        out.append('$').append(param);
        i++;
      } else {
        out.append(c);
        i++;
      }
    }
    return param == 0 ? sql : out.toString();
  }

  private static int copyQuoted(String sql, int start, char quote, StringBuilder out) {
    int len = sql.length();
    out.append(quote);
    int i = start + 1;
    while (i < len) {
      char c = sql.charAt(i);
      out.append(c);
      i++;
      if (c == quote) {
        if (i < len && sql.charAt(i) == quote) {
          out.append(quote);
          i++;
        } else {
          break;
        }
      }
    }
    return i;
  }

  /// If `sql` at `start` begins a valid PostgreSQL dollar-quote tag (`$$` or `$ident$`), returns
  /// the index of the closing `$`; otherwise returns `-1`.
  private static int dollarTagEnd(String sql, int start) {
    int len = sql.length();
    if (start + 1 >= len) {
      return -1;
    }
    char next = sql.charAt(start + 1);
    if (next == '$') {
      return start + 1;
    }
    if (!isTagStart(next)) {
      return -1;
    }
    for (int i = start + 2; i < len; i++) {
      char ch = sql.charAt(i);
      if (ch == '$') {
        return i;
      }
      if (!isTagPart(ch)) {
        return -1;
      }
    }
    return -1;
  }

  private static boolean isTagStart(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
  }

  private static boolean isTagPart(char c) {
    return isTagStart(c) || (c >= '0' && c <= '9');
  }
}
