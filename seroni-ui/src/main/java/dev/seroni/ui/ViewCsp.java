package dev.seroni.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/// The `Content-Security-Policy` of a server-rendered Datastar + JTE page.
///
/// Strict policy with only the two relaxations required by Datastar 1.0.5 and the UI kit:
/// `script-src 'self' 'unsafe-eval'` (Datastar's `Function` evaluator; no inline scripts) and
/// `style-src-attr 'unsafe-inline'` (a few inline style attributes; external/block styles stay
/// `'self'`).
public final class ViewCsp {

  private ViewCsp() {}

  private static final Pattern HASH = Pattern.compile("sha(256|384|512)-[A-Za-z0-9+/]+={0,2}");
  private static final Pattern IMAGE_SOURCE =
      Pattern.compile("https://(\\*\\.)?[a-z0-9-]+(\\.[a-z0-9-]+)*(:[1-9][0-9]{0,4})?");

  public static String policy(String... scriptHashes) {
    return policy(List.of(scriptHashes), List.of());
  }

  public static String policy(List<String> scriptHashes, List<String> imageSources) {
    StringBuilder script = new StringBuilder("script-src 'self' 'unsafe-eval'");
    for (String hash : scriptHashes) {
      if (!HASH.matcher(hash).matches()) {
        throw new IllegalArgumentException(
            "a script hash must be sha256-, sha384- or sha512- followed by base64, without quotes");
      }
      script.append(" '").append(hash).append('\'');
    }
    StringBuilder img = new StringBuilder("img-src 'self' data:");
    List<String> seen = new ArrayList<>();
    for (String source : imageSources) {
      String src = imageSource(source);
      if (!seen.contains(src)) {
        seen.add(src);
        img.append(' ').append(src);
      }
    }
    return "default-src 'self'; "
        + script
        + "; style-src 'self'; style-src-attr 'unsafe-inline'; "
        + img
        + "; font-src 'self';"
        + " connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self';"
        + " object-src 'none'";
  }

  private static String imageSource(String source) {
    boolean ok = source != null;
    String src = "";
    if (ok) {
      StringBuilder lower = new StringBuilder(source.length());
      for (int i = 0; i < source.length(); i++) {
        char c = source.charAt(i);
        lower.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
      }
      src = lower.toString();
      ok = IMAGE_SOURCE.matcher(src).matches();
      int colon = src.lastIndexOf(':');
      if (ok && colon > "https".length()) {
        ok = Integer.parseInt(src.substring(colon + 1)) <= 65535;
      }
    }
    if (!ok) {
      throw new IllegalArgumentException(
          "image source "
              + (source == null ? "null" : '"' + source + '"')
              + " must be an https origin, https://host or https://host:port, optionally with one"
              + " leading wildcard label (https://*.example.org), with nothing after the host or"
              + " port");
    }
    return src;
  }
}
