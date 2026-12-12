package io.belac.larajava.head;

import io.belac.larajava.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/// An extra `<meta>` or `<link>` tag rendered in the document `<head>`.
@ValueBased
public record HeadTag(String tagName, Map<String, String> attributes) {

  public HeadTag {
    attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
  }

  public static HeadTag meta(String name, String content) {
    Map<String, String> attrs = new LinkedHashMap<>(2);
    attrs.put("name", name);
    attrs.put("content", content);
    return new HeadTag("meta", attrs);
  }

  public static HeadTag property(String property, String content) {
    Map<String, String> attrs = new LinkedHashMap<>(2);
    attrs.put("property", property);
    attrs.put("content", content);
    return new HeadTag("meta", attrs);
  }

  public static HeadTag link(String rel, String href) {
    Map<String, String> attrs = new LinkedHashMap<>(2);
    attrs.put("rel", rel);
    attrs.put("href", href);
    return new HeadTag("link", attrs);
  }
}
