package io.belac.larajava.inertia;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.head.Head;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.json.Json;
import io.belac.larajava.session.Session;
import io.belac.larajava.view.Html;
import io.belac.larajava.view.ViewRegistry;
import io.belac.larajava.view.Views;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.util.RawValue;

/// Builds the page object the client renders and the response that carries it.
final class InertiaPage {

  // Session keys, the same as Inertia's Laravel adapter uses.
  static final String FLASH_KEY = "inertia.flash_data";
  static final String CLEAR_HISTORY_KEY = "inertia.clear_history";
  static final String PRESERVE_FRAGMENT_KEY = "inertia.preserve_fragment";

  /// The prop that carries the page's head tags, read by the client's `serverHead` option.
  static final String HEAD_PROP = "head";

  /// The `data-inertia` key in an element's opening tag.
  private static final Pattern INERTIA_KEY =
      Pattern.compile("^<[^>]*?\\sdata-inertia=[\"']([^\"']*)[\"']");

  private InertiaPage() {}

  static boolean isHeadProp(String key) {
    return key.equals(HEAD_PROP) || key.startsWith(HEAD_PROP + ".");
  }

  /// Fails for props that would replace the head prop, since the client adds that prop's
  /// strings to the document as markup.
  static void guardHead(String kind, Map<String, ?> props) {
    for (String key : props.keySet()) {
      if (isHeadProp(key)) {
        throw new InertiaException(
            "the " + kind + " prop \"" + key + "\" would replace the page's head, which is sent"
                + " as the prop \"" + HEAD_PROP + "\": rename it");
      }
    }
  }

  static Response render(String component, Map<String, ?> props) {
    InertiaState state = Inertia.state("render");
    Request request = Current.request();
    guardHead("page", props);

    PropResolver resolver = new PropResolver(request, component, Current.app().clock());
    Map<String, @Nullable Object> resolved = resolver.resolve(state.shared, props);
    String url = request.rawQuery() == null
        ? request.path()
        : request.path() + "?" + request.rawQuery();

    Map<String, @Nullable Object> page = new LinkedHashMap<>(16);
    page.put("component", component);
    page.put("props", resolved);
    page.put("url", url);
    page.put("version", state.version);
    putList(page, "sharedProps", resolver.sharedProps);
    putList(page, "mergeProps", resolver.mergeProps);
    putList(page, "prependProps", resolver.prependProps);
    putList(page, "deepMergeProps", resolver.deepMergeProps);
    putList(page, "matchPropsOn", resolver.matchPropsOn);
    if (!resolver.deferredProps.isEmpty()) {
      page.put("deferredProps", resolver.deferredProps);
    }
    putList(page, "rescuedProps", resolver.rescuedProps);
    if (!resolver.onceProps.isEmpty()) {
      page.put("onceProps", resolver.onceProps);
    }
    if (!resolver.scrollProps.isEmpty()) {
      page.put("scrollProps", resolver.scrollProps);
    }
    if (!resolver.liveProps.isEmpty()) {
      page.put("liveProps", resolver.liveProps);
    }
    Session session = request.hasSession() ? request.session() : null;
    if (session != null && session.exists(CLEAR_HISTORY_KEY)) {
      session.forget(CLEAR_HISTORY_KEY);
      page.put("clearHistory", true);
    }
    if (state.encryptHistory) {
      page.put("encryptHistory", true);
    }
    if (session != null && session.exists(PRESERVE_FRAGMENT_KEY)) {
      session.forget(PRESERVE_FRAGMENT_KEY);
      page.put("preserveFragment", true);
    }
    if (session != null
        && session.get(FLASH_KEY) instanceof Map<?, ?> flashed
        && !flashed.isEmpty()) {
      session.forget(FLASH_KEY);
      // Each value is the JSON it was flashed as, written into the page as it is.
      Map<String, Object> flash = new LinkedHashMap<>(flashed.size() * 2);
      for (Map.Entry<?, ?> entry : flashed.entrySet()) {
        flash.put(String.valueOf(entry.getKey()), new RawValue(String.valueOf(entry.getValue())));
      }
      page.put("flash", flash);
    }

    // Escaping for HTML lets the root view hold the page in a script element.
    String encoded = escapeForHtml(Json.string(page));
    if (request.header(InertiaHeaders.INERTIA) != null) {
      return Response.bytes(200, encoded.getBytes(StandardCharsets.UTF_8), "application/json")
          .withHeader(InertiaHeaders.INERTIA, "true");
    }
    return rootView(state, component, resolved, url, encoded);
  }

  private static void putList(Map<String, @Nullable Object> page, String key, List<String> items) {
    if (!items.isEmpty()) {
      page.put(key, items);
    }
  }

  private static Response rootView(
      InertiaState state,
      String component,
      Map<String, @Nullable Object> props,
      String url,
      String encoded) {
    if (!ViewRegistry.KEY.isBound()) {
      throw new InertiaException(
          "a full page visit renders the root view \"" + state.rootView + "\", but the"
              + " application has no views: bind ViewRegistry.KEY, for example with JteViews");
    }
    List<String> tags = Head.tags();
    SsrPage rendered = null;
    InertiaSsr ssr = state.ssr;
    if (ssr != null && !state.withoutSsr) {
      rendered = ssr.render(encoded);
    }
    String body;
    if (rendered != null) {
      body = rendered.body();
      tags = withForeign(tags, rendered.head());
    } else {
      String id = Html.escape(state.rootId);
      body = "<script data-page=\"" + id + "\" type=\"application/json\">" + encoded
          + "</script><div id=\"" + id + "\"></div>";
    }
    Map<String, @Nullable Object> data = state.viewData;
    InertiaRoot root = new InertiaRoot(
        component,
        props,
        url,
        state.version,
        Html.raw(String.join("\n", tags)),
        Html.raw(body),
        rendered != null,
        data == null ? Map.of() : data);
    return Views.make(state.rootView).with("page", root).toResponse();
  }

  /// The head's tags, then the elements server-side rendering returned whose `data-inertia`
  /// key none of the head's tags has. The rest are the head's metadata again, rendered from
  /// the head prop.
  private static List<String> withForeign(List<String> tags, List<String> rendered) {
    if (rendered.isEmpty()) {
      return tags;
    }
    Set<String> keys = new HashSet<>();
    for (String tag : tags) {
      Matcher match = INERTIA_KEY.matcher(tag);
      if (match.find()) {
        keys.add(match.group(1));
      }
    }
    List<String> all = new ArrayList<>(tags);
    for (String element : rendered) {
      Matcher match = INERTIA_KEY.matcher(element);
      if (!match.find() || !keys.contains(match.group(1))) {
        all.add(element);
      }
    }
    return all;
  }

  /// Writes `<`, `>`, `&` and the line separators U+2028 and U+2029 as `\\uXXXX` escapes. In
  /// JSON they can only stand inside strings, so the document means the same.
  static String escapeForHtml(String json) {
    int n = json.length();
    int i = 0;
    while (i < n && !needsEscape(json.charAt(i))) {
      i++;
    }
    if (i == n) {
      return json;
    }
    StringBuilder out = new StringBuilder(n + 64).append(json, 0, i);
    for (; i < n; i++) {
      char c = json.charAt(i);
      switch (c) {
        case '<' -> out.append("\\u003c");
        case '>' -> out.append("\\u003e");
        case '&' -> out.append("\\u0026");
        case '\u2028' -> out.append("\\u2028");
        case '\u2029' -> out.append("\\u2029");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  private static boolean needsEscape(char c) {
    return c == '<' || c == '>' || c == '&' || c == '\u2028' || c == '\u2029';
  }
}
