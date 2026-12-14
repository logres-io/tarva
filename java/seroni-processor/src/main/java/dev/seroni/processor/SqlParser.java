package dev.seroni.processor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/// Zero-dependency SQL lexer for `@Sql` / `@SqlFile` compile-time parameter extraction, `:param`
/// rewriting to `?`, mutation detection, and table-name extraction for optional schema checks.
final class SqlParser {

  private SqlParser() {}

  static ParsedSql parse(String sql) {
    StringBuilder out = new StringBuilder(sql.length());
    List<String> params = new ArrayList<>();
    List<String> words = new ArrayList<>();
    int n = sql.length();
    int i = 0;

    while (i < n) {
      char c = sql.charAt(i);
      // Single-line comment: -- ... \n
      if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
        int start = i;
        i += 2;
        while (i < n && sql.charAt(i) != '\n') {
          i++;
        }
        out.append(sql, start, i);
        continue;
      }
      // Block comment: /* ... */
      if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
        int start = i;
        i += 2;
        while (i + 1 < n && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
          i++;
        }
        if (i + 1 < n) {
          i += 2;
        }
        out.append(sql, start, i);
        continue;
      }
      // Single-quoted string literal ('...' with '' escape)
      if (c == '\'') {
        int start = i++;
        while (i < n) {
          if (sql.charAt(i) == '\'') {
            i++;
            if (i < n && sql.charAt(i) == '\'') {
              i++;
              continue;
            }
            break;
          }
          i++;
        }
        out.append(sql, start, i);
        continue;
      }
      // Double-quoted or backtick identifier
      if (c == '"' || c == '`') {
        char quote = c;
        int start = i++;
        StringBuilder ident = new StringBuilder();
        while (i < n) {
          char ch = sql.charAt(i);
          if (ch == quote) {
            i++;
            if (i < n && sql.charAt(i) == quote) {
              ident.append(quote);
              i++;
              continue;
            }
            break;
          }
          ident.append(ch);
          i++;
        }
        out.append(sql, start, i);
        words.add(ident.toString());
        continue;
      }
      // PostgreSQL cast operator ::type (never treat as :param)
      if (c == ':' && i + 1 < n && sql.charAt(i + 1) == ':') {
        out.append("::");
        i += 2;
        continue;
      }
      // Named parameter :paramName
      if (c == ':' && i + 1 < n && isIdentStart(sql.charAt(i + 1))) {
        int start = i + 1;
        int end = start + 1;
        while (end < n && isIdentPart(sql.charAt(end))) {
          end++;
        }
        params.add(sql.substring(start, end));
        out.append('?');
        i = end;
        continue;
      }
      // SQL words / punctuation tokens for statement & table analysis
      if (isIdentStart(c)) {
        int start = i++;
        while (i < n && (isIdentPart(sql.charAt(i)) || sql.charAt(i) == '.')) {
          i++;
        }
        String token = sql.substring(start, i);
        out.append(token);
        words.add(token);
        continue;
      }
      if (c == '(' || c == ')' || c == ',') {
        words.add(String.valueOf(c));
      }
      out.append(c);
      i++;
    }

    boolean isMutation = detectMutation(words);
    Set<String> tables = extractReferencedTables(words);
    return new ParsedSql(out.toString().strip(), params, isMutation, tables);
  }

  /// Extracts all table and view names declared via `CREATE [TEMP|TEMPORARY] TABLE/VIEW` in a
  /// SQL schema dump (lowercase).
  static Set<String> parseSchemaTables(String schemaSql) {
    Set<String> tables = new LinkedHashSet<>();
    ParsedSql lexed = parse(schemaSql);
    // Re-tokenize schemaSql cleanly to find CREATE [TEMP|TEMPORARY] TABLE|VIEW [IF NOT EXISTS] name
    List<String> words = tokenizeWords(lexed.rewrittenSql);
    for (int i = 0; i < words.size(); i++) {
      if (!words.get(i).equalsIgnoreCase("CREATE")) {
        continue;
      }
      int j = i + 1;
      if (j < words.size()
          && (words.get(j).equalsIgnoreCase("TEMP")
              || words.get(j).equalsIgnoreCase("TEMPORARY")
              || words.get(j).equalsIgnoreCase("OR"))) {
        if (words.get(j).equalsIgnoreCase("OR")
            && j + 1 < words.size()
            && words.get(j + 1).equalsIgnoreCase("REPLACE")) {
          j += 2;
        } else {
          j++;
        }
      }
      if (j >= words.size()
          || (!words.get(j).equalsIgnoreCase("TABLE") && !words.get(j).equalsIgnoreCase("VIEW"))) {
        continue;
      }
      j++;
      if (j + 2 < words.size()
          && words.get(j).equalsIgnoreCase("IF")
          && words.get(j + 1).equalsIgnoreCase("NOT")
          && words.get(j + 2).equalsIgnoreCase("EXISTS")) {
        j += 3;
      }
      if (j < words.size()) {
        String name = stripSchemaPrefix(words.get(j));
        if (!name.isEmpty() && !name.equals("(")) {
          tables.add(name.toLowerCase(Locale.ROOT));
        }
      }
    }
    return tables;
  }

  private static boolean detectMutation(List<String> words) {
    if (words.isEmpty()) {
      return false;
    }
    String first = words.get(0).toUpperCase(Locale.ROOT);
    boolean mut = first.equals("INSERT") || first.equals("UPDATE") || first.equals("DELETE");
    if (!mut) {
      return false;
    }
    for (String w : words) {
      if (w.equalsIgnoreCase("RETURNING")) {
        return false;
      }
    }
    return true;
  }

  private static Set<String> extractReferencedTables(List<String> words) {
    Set<String> ctes = new LinkedHashSet<>();
    for (int i = 0; i + 1 < words.size(); i++) {
      if (words.get(i).equalsIgnoreCase("WITH")) {
        int j = i + 1;
        if (j < words.size() && words.get(j).equalsIgnoreCase("RECURSIVE")) {
          j++;
        }
        if (j < words.size() && isWord(words.get(j))) {
          ctes.add(words.get(j).toLowerCase(Locale.ROOT));
        }
      } else if (words.get(i).equals(",") && i + 2 < words.size()
          && words.get(i + 2).equalsIgnoreCase("AS")
          && isWord(words.get(i + 1))) {
        ctes.add(words.get(i + 1).toLowerCase(Locale.ROOT));
      }
    }

    Set<String> tables = new LinkedHashSet<>();
    for (int i = 0; i + 1 < words.size(); i++) {
      String kw = words.get(i).toUpperCase(Locale.ROOT);
      if (kw.equals("FROM") || kw.equals("JOIN") || kw.equals("INTO") || kw.equals("UPDATE")) {
        String next = words.get(i + 1);
        if (next.equals("(") || next.equals(")") || next.equals(",")) {
          continue;
        }
        String table = stripSchemaPrefix(next).toLowerCase(Locale.ROOT);
        if (!table.isEmpty() && !ctes.contains(table) && !isSqlKeyword(table)) {
          tables.add(table);
        }
      }
    }
    return tables;
  }

  private static List<String> tokenizeWords(String sql) {
    List<String> words = new ArrayList<>();
    int n = sql.length();
    int i = 0;
    while (i < n) {
      char c = sql.charAt(i);
      if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
        while (i < n && sql.charAt(i) != '\n') {
          i++;
        }
        continue;
      }
      if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
        i += 2;
        while (i + 1 < n && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
          i++;
        }
        i += 2;
        continue;
      }
      if (c == '"' || c == '`') {
        char q = c;
        int start = ++i;
        while (i < n && sql.charAt(i) != q) {
          i++;
        }
        words.add(sql.substring(start, i));
        i++;
        continue;
      }
      if (isIdentStart(c)) {
        int start = i++;
        while (i < n && (isIdentPart(sql.charAt(i)) || sql.charAt(i) == '.')) {
          i++;
        }
        words.add(sql.substring(start, i));
        continue;
      }
      if (c == '(') {
        words.add("(");
      }
      i++;
    }
    return words;
  }

  private static String stripSchemaPrefix(String token) {
    int dot = token.lastIndexOf('.');
    return dot >= 0 ? token.substring(dot + 1) : token;
  }

  private static boolean isWord(String token) {
    return !token.isEmpty() && isIdentStart(token.charAt(0));
  }

  private static boolean isSqlKeyword(String lower) {
    return switch (lower) {
      case "select", "where", "set", "values", "only", "lateral", "unnest", "generate_series" -> true;
      default -> false;
    };
  }

  private static boolean isIdentStart(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
  }

  private static boolean isIdentPart(char c) {
    return isIdentStart(c) || (c >= '0' && c <= '9');
  }
}
