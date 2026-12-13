package io.belac.larajava.database.pagination;

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.UrlCodec;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// How a paginator writes its page URLs, captured when the paginator is made, so the URLs can
/// be written later on any thread.
///
/// @param origin `APP_URL`, or `http://` and the request's `Host`; empty when neither is known
/// @param path the page's URL without a query string: the origin and the request's path
/// @param requestQuery the request's raw query string, for [#withQueryString()]
/// @param query the parameters every URL carries before the page number, in order
/// @param parameter the page number's parameter
@ValueBased
record PageUrls(
    String origin,
    String path,
    @Nullable String requestQuery,
    Map<String, List<String>> query,
    String parameter) {

  /// The URLs of the current request's page, or of `APP_URL` outside a request.
  static PageUrls current(String parameter) {
    if (!Current.inRequest()) {
      String origin = appUrl();
      return new PageUrls(origin, join(origin, ""), null, Map.of(), parameter);
    }
    Request request = Current.request();
    String origin = appUrl();
    if (origin.isEmpty()) {
      String host = request.header("Host");
      origin = host == null || host.isEmpty() ? "" : "http://" + host;
    }
    return new PageUrls(
        origin, join(origin, request.path()), request.rawQuery(), Map.of(), parameter);
  }

  /// `APP_URL` without a trailing `/`, or empty when unset or outside an application.
  private static String appUrl() {
    if (!Current.hasApp()) {
      return "";
    }
    String url = Current.app().config().string("app.url", "");
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  /// The origin and a path, without a trailing `/` (Laravel's `path`); `/` alone stays when
  /// there is no origin.
  private static String join(String origin, String path) {
    String p = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    if (origin.isEmpty()) {
      return p;
    }
    if (p.isEmpty() || p.equals("/")) {
      return origin;
    }
    return p.startsWith("/") ? origin + p : origin + "/" + p;
  }

  /// The URL of page `page`: the path, the [#query] parameters, then the page number.
  String url(int page) {
    return url(Integer.toString(page));
  }

  /// The URL carrying `parameter = value` (URL-encoded).
  String url(String value) {
    StringBuilder sb = new StringBuilder(path.length() + value.length() + 32).append(path);
    sb.append(path.indexOf('?') >= 0 ? '&' : '?');
    for (Map.Entry<String, List<String>> e : query.entrySet()) {
      String name = UrlCodec.encodeQuery(e.getKey());
      for (String v : e.getValue()) {
        sb.append(name).append('=').append(UrlCodec.encodeQuery(v)).append('&');
      }
    }
    return sb.append(UrlCodec.encodeQuery(parameter))
        .append('=')
        .append(UrlCodec.encodeQuery(value))
        .toString();
  }

  /// These URLs carrying the request's query string too, except the page number.
  PageUrls withQueryString() {
    Map<String, List<String>> request = UrlCodec.parseQuery(requestQuery);
    if (request.isEmpty()) {
      return this;
    }
    Map<String, List<String>> merged = new LinkedHashMap<>(query);
    for (Map.Entry<String, List<String>> e : request.entrySet()) {
      if (!e.getKey().equals(parameter)) {
        merged.put(e.getKey(), List.copyOf(e.getValue()));
      }
    }
    return withQuery(merged);
  }

  /// These URLs carrying `parameters` too; empty values and the page parameter are left out.
  PageUrls appends(Map<String, String> parameters) {
    Map<String, List<String>> merged = new LinkedHashMap<>(query);
    for (Map.Entry<String, String> e : parameters.entrySet()) {
      String value = e.getValue();
      if (value != null && !value.isEmpty() && !e.getKey().equals(parameter)) {
        merged.put(e.getKey(), List.of(value));
      }
    }
    return withQuery(merged);
  }

  /// These URLs on another path: a full URL (`https://…`) as it is, anything else after the
  /// origin.
  PageUrls withPath(String newPath) {
    boolean absolute = newPath.startsWith("http://") || newPath.startsWith("https://");
    String full = absolute ? join("", newPath) : join(origin, newPath);
    return new PageUrls(origin, full, requestQuery, query, parameter);
  }

  private PageUrls withQuery(Map<String, List<String>> merged) {
    return new PageUrls(
        origin, path, requestQuery, Collections.unmodifiableMap(merged), parameter);
  }
}
