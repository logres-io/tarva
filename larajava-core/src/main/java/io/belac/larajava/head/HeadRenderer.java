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
    String appName = Current.hasApp() ? Current.app().name() : "Larajava";
    StringBuilder sb = new StringBuilder(256);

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
    sb.append("<title>").append(Html.escape(renderedTitle)).append("</title>\n");

    if (head.description() != null && !head.description().isEmpty()) {
      metaName(sb, "description", head.description());
    }
    if (head.robots() != null && !head.robots().isEmpty()) {
      metaName(sb, "robots", head.robots());
    }
    String canonical = resolveCanonical(head);
    if (canonical != null && !canonical.isEmpty()) {
      sb.append("<link rel=\"canonical\" href=\"").append(Html.escape(canonical)).append("\">\n");
    }

    String ogTitle = head.ogTitle() != null ? head.ogTitle() : pageTitle;
    String ogDesc = head.ogDescription() != null ? head.ogDescription() : head.description();
    String ogUrl = head.ogUrl() != null ? head.ogUrl() : canonical;
    if (head.ogType() != null) {
      metaProp(sb, "og:type", head.ogType());
    }
    if (head.siteName() != null) {
      metaProp(sb, "og:site_name", head.siteName());
    }
    if (ogTitle != null && !ogTitle.isEmpty() && hasSocial(head)) {
      metaProp(sb, "og:title", ogTitle);
    }
    if (ogDesc != null && !ogDesc.isEmpty() && hasSocial(head)) {
      metaProp(sb, "og:description", ogDesc);
    }
    if (ogUrl != null && !ogUrl.isEmpty() && hasSocial(head)) {
      metaProp(sb, "og:url", ogUrl);
    }
    if (head.ogImage() != null && !head.ogImage().isEmpty()) {
      metaProp(sb, "og:image", head.ogImage());
    }

    if (head.twitterCard() != null && !head.twitterCard().isEmpty()) {
      metaName(sb, "twitter:card", head.twitterCard());
    }
    if (head.twitterSite() != null && !head.twitterSite().isEmpty()) {
      metaName(sb, "twitter:site", head.twitterSite());
    }

    for (HeadTag tag : head.extraTags()) {
      sb.append('<').append(Html.escape(tag.tagName()));
      for (Map.Entry<String, String> attr : tag.attributes().entrySet()) {
        sb.append(' ')
            .append(Html.escape(attr.getKey()))
            .append("=\"")
            .append(Html.escape(attr.getValue()))
            .append('"');
      }
      sb.append(">\n");
    }

    for (Object ld : head.jsonLd()) {
      String json = Json.string(ld).replace("</", "<\\/");
      sb.append("<script type=\"application/ld+json\">").append(json).append("</script>\n");
    }

    return Html.raw(sb.toString());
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

  private static void metaName(StringBuilder sb, String name, String content) {
    sb.append("<meta name=\"")
        .append(Html.escape(name))
        .append("\" content=\"")
        .append(Html.escape(content))
        .append("\">\n");
  }

  private static void metaProp(StringBuilder sb, String prop, String content) {
    sb.append("<meta property=\"")
        .append(Html.escape(prop))
        .append("\" content=\"")
        .append(Html.escape(content))
        .append("\">\n");
  }
}
