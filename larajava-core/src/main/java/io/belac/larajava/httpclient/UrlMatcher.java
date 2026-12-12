package io.belac.larajava.httpclient;

/// Glob `*` matching helper used by [HttpFake] URL patterns (matching anywhere in the URL unless
/// anchored by scheme).
final class UrlMatcher {

  private UrlMatcher() {}

  static boolean matches(String pattern, String target) {
    if ("*".equals(pattern)) {
      return true;
    }
    // Strip scheme from target if pattern does not include "://".
    String haystack = pattern.contains("://") ? target : stripScheme(target);
    return glob(pattern, haystack);
  }

  static boolean glob(String pattern, String text) {
    int p = 0;
    int t = 0;
    int starIdx = -1;
    int match = 0;
    while (t < text.length()) {
      if (p < pattern.length() && pattern.charAt(p) == text.charAt(t)) {
        p++;
        t++;
      } else if (p < pattern.length() && pattern.charAt(p) == '*') {
        starIdx = p;
        match = t;
        p++;
      } else if (starIdx != -1) {
        p = starIdx + 1;
        match++;
        t = match;
      } else {
        return false;
      }
    }
    while (p < pattern.length() && pattern.charAt(p) == '*') {
      p++;
    }
    return p == pattern.length();
  }

  private static String stripScheme(String url) {
    int idx = url.indexOf("://");
    return idx >= 0 ? url.substring(idx + 3) : url;
  }
}
