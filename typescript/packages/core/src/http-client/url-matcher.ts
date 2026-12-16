/**
 * Glob `*` URL matcher used by `HttpFake` rules and `allowStrayRequests` patterns.
 * Matches anywhere in the URL; strips the scheme from `target` when `pattern` does not include `://`.
 */
export function matchesUrl(pattern: string, target: string): boolean {
  if (pattern === "*") return true;
  let haystack = pattern.includes("://") ? target : stripScheme(target);
  if (!pattern.includes("@")) {
    haystack = stripUserinfo(haystack);
  }
  return globMatch(pattern, haystack);
}

export function globMatch(pattern: string, text: string): boolean {
  let p = 0;
  let t = 0;
  let starIdx = -1;
  let match = 0;
  while (t < text.length) {
    if (p < pattern.length && pattern.charCodeAt(p) === text.charCodeAt(t)) {
      p++;
      t++;
    } else if (p < pattern.length && pattern.charCodeAt(p) === 42 /* '*' */) {
      starIdx = p;
      match = t;
      p++;
    } else if (starIdx !== -1) {
      p = starIdx + 1;
      match++;
      t = match;
    } else {
      return false;
    }
  }
  while (p < pattern.length && pattern.charCodeAt(p) === 42 /* '*' */) {
    p++;
  }
  return p === pattern.length;
}

function stripScheme(url: string): string {
  const idx = url.indexOf("://");
  return idx >= 0 ? url.slice(idx + 3) : url;
}

function stripUserinfo(url: string): string {
  const schemeIdx = url.indexOf("://");
  const start = schemeIdx >= 0 ? schemeIdx + 3 : 0;
  const slashIdx = url.indexOf("/", start);
  const authorityEnd = slashIdx >= 0 ? slashIdx : url.length;
  const atIdx = url.indexOf("@", start);
  if (atIdx >= 0 && atIdx < authorityEnd) {
    return url.slice(0, start) + url.slice(atIdx + 1);
  }
  return url;
}

/**
 * Expands RFC 6570-style `{name}` (single-segment percent-encoded) and `{+name}` (unencoded)
 * template placeholders in a URL string.
 */
export function expandUrlTemplate(
  template: string,
  params: Readonly<Record<string, string | number>>,
): string {
  if (!template.includes("{")) return template;
  return template.replace(/\{(\+?)([A-Za-z0-9_.-]+)\}/g, (match, plus: string, name: string) => {
    const val = params[name];
    if (val === undefined) return match;
    const str = String(val);
    return plus === "+" ? str : encodeURIComponent(str);
  });
}

/**
 * Strips credentials and query/fragment from a URL when `redactUrl()` is enabled for logs & errors.
 */
export function sanitizeUrl(rawUrl: string, redact: boolean): string {
  if (!redact) return rawUrl;
  try {
    const parsed = new URL(rawUrl);
    parsed.username = "";
    parsed.password = "";
    parsed.search = "";
    parsed.hash = "";
    return parsed.toString();
  } catch {
    const qIdx = rawUrl.indexOf("?");
    return qIdx >= 0 ? rawUrl.slice(0, qIdx) : rawUrl;
  }
}
