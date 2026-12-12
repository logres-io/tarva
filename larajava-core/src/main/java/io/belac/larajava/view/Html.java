package io.belac.larajava.view;

import io.belac.larajava.ValueBased;

/// Trusted HTML markup that template engines output without escaping again (matching Go's
/// `template.HTML` and Rust's `Html::raw`). Never wrap untrusted user input without sanitizing it.
@ValueBased
public record Html(String value) {

  public static final Html EMPTY = new Html("");

  public static Html raw(String html) {
    return html.isEmpty() ? EMPTY : new Html(html);
  }

  /// Escapes HTML special characters (`&`, `<`, `>`, `"`, `'`) for safe text and attribute output.
  public static String escape(String text) {
    int n = text.length();
    StringBuilder sb = null;
    for (int i = 0; i < n; i++) {
      char c = text.charAt(i);
      String repl = switch (c) {
        case '&' -> "&amp;";
        case '<' -> "&lt;";
        case '>' -> "&gt;";
        case '"' -> "&quot;";
        case '\'' -> "&#39;";
        default -> null;
      };
      if (repl != null) {
        if (sb == null) {
          sb = new StringBuilder(n + 16);
          sb.append(text, 0, i);
        }
        sb.append(repl);
      } else if (sb != null) {
        sb.append(c);
      }
    }
    return sb == null ? text : sb.toString();
  }

  @Override
  public String toString() {
    return value;
  }
}
