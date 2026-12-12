package io.belac.larajava.head;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Request;
import io.belac.larajava.json.Json;
import io.belac.larajava.routing.Urls;
import io.belac.larajava.view.Html;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Renders [Head] metadata to properly escaped HTML `<title>`, `<meta>`, `<link>` and JSON-LD tags.
final class HeadRenderer {

  private HeadRenderer() {}

  static Html render(Head head, @Nullable String titleOverride) {
    return tags(head, titleOverride).render();
  }

  static HeadTags tags(Head head, @Nullable String titleOverride) {
    String appName = Current.hasApp() ? Current.app().name() : "Larajava";
    HeadTags tags = new HeadTags();

    String pageTitle = titleOverride != null ? titleOverride : head.title();
    String renderedTitle;
    if (pageTitle != null && !pageTitle.isEmpty()) {
      String template = head.titleTemplate() != null
          ? head.titleTemplate()
          : "%s \u00b7 " + appName;
      renderedTitle = template.contains("%s") ? template.replace("%s", pageTitle) : pageTitle;
    } else {
      renderedTitle = appName;
    }
    tags.add("title", "title", ">" + Html.escape(renderedTitle) + "</title>");

    if (head.description() != null && !head.description().isEmpty()) {
      metaName(tags, "description", head.description());
    }
    if (head.robots() != null && !head.robots().isEmpty()) {
      metaName(tags, "robots", head.robots());
    }
    String canonical = resolveCanonical(head);
    if (canonical != null && !canonical.isEmpty()) {
      tags.add("canonical", "link", " rel=\"canonical\" href=\"" + Html.escape(canonical) + "\">");
    }

    String ogTitle = head.ogTitle() != null ? head.ogTitle() : pageTitle;
    String ogDesc = head.ogDescription() != null ? head.ogDescription() : head.description();
    String ogUrl = head.ogUrl() != null ? head.ogUrl() : canonical;
    if (head.ogType() != null) {
      metaProp(tags, "og:type", head.ogType());
    }
    if (head.siteName() != null) {
      metaProp(tags, "og:site_name", head.siteName());
    }
    if (ogTitle != null && !ogTitle.isEmpty() && hasSocial(head)) {
      metaProp(tags, "og:title", ogTitle);
    }
    if (ogDesc != null && !ogDesc.isEmpty() && hasSocial(head)) {
      metaProp(tags, "og:description", ogDesc);
    }
    if (ogUrl != null && !ogUrl.isEmpty() && hasSocial(head)) {
      metaProp(tags, "og:url", ogUrl);
    }
    if (head.ogImage() != null && !head.ogImage().isEmpty()) {
      metaProp(tags, "og:image", head.ogImage());
    }

    if (head.twitterCard() != null && !head.twitterCard().isEmpty()) {
      metaName(tags, "twitter:card", head.twitterCard());
    }
    if (head.twitterSite() != null && !head.twitterSite().isEmpty()) {
      metaName(tags, "twitter:site", head.twitterSite());
    }

    for (HeadTag tag : head.extraTags()) {
      StringBuilder rest = new StringBuilder(64);
      StringBuilder key = new StringBuilder(32).append(tag.tagName());
      int n = 0;
      for (Map.Entry<String, String> attr : tag.attributes().entrySet()) {
        rest.append(' ')
            .append(Html.escape(attr.getKey()))
            .append("=\"")
            .append(Html.escape(attr.getValue()))
            .append('"');
        // A meta tag is named by its first attribute, a link by its rel and href.
        if (n++ == 0 || !"meta".equals(tag.tagName())) {
          key.append(':').append(attr.getValue());
        }
      }
      tags.add(key.toString(), Html.escape(tag.tagName()), rest.append('>').toString());
    }

    for (Object ld : head.jsonLd()) {
      String json = Json.string(ld).replace("</", "<\\/");
      tags.add(
          "schema:" + Integer.toHexString(json.hashCode()),
          "script",
          " type=\"application/ld+json\">" + json + "</script>");
    }

    return tags;
  }

  private static boolean hasSocial(Head head) {
    return head.ogType() != null
        || head.ogTitle() != null
        || head.ogDescription() != null
        || head.ogImage() != null
        || head.ogUrl() != null
        || head.siteName() != null
        || head.twitterCard() != null;
  }

  private static @Nullable String resolveCanonical(Head head) {
    CanonicalMode mode = head.canonicalMode();
    if (mode == null || mode == CanonicalMode.NONE) {
      return null;
    }
    if (mode == CanonicalMode.EXPLICIT) {
      String url = head.canonicalUrl();
      if (url == null || url.isEmpty()) {
        return null;
      }
      return url.startsWith("http://") || url.startsWith("https://") ? url : Urls.to(url);
    }
    if (!Current.inRequest()) {
      return null;
    }
    Request req = Current.request();
    String base = Urls.to(req.path());
    if (head.canonicalKeepQuery().isEmpty()) {
      return base;
    }
    StringBuilder sb = new StringBuilder(base);
    boolean first = true;
    for (String keep : head.canonicalKeepQuery()) {
      List<String> vals = req.queryAll(keep);
      for (String v : vals) {
        sb.append(first ? '?' : '&')
            .append(URLEncoder.encode(keep, StandardCharsets.UTF_8))
            .append('=')
            .append(URLEncoder.encode(v, StandardCharsets.UTF_8));
        first = false;
      }
    }
    return sb.toString();
  }

  private static void metaName(HeadTags tags, String name, String content) {
    tags.add(
        name,
        "meta",
        " name=\"" + Html.escape(name) + "\" content=\"" + Html.escape(content) + "\">");
  }

  private static void metaProp(HeadTags tags, String prop, String content) {
    tags.add(
        prop,
        "meta",
        " property=\"" + Html.escape(prop) + "\" content=\"" + Html.escape(content) + "\">");
  }
}
