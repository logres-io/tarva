package io.belac.larajava.head;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Fluent builder for [Head].
public final class HeadBuilder {

  private @Nullable String title;
  private @Nullable String titleTemplate;
  private @Nullable String description;
  private @Nullable CanonicalMode canonicalMode;
  private @Nullable String canonicalUrl;
  private List<String> canonicalKeepQuery = List.of();
  private @Nullable String robots;
  private @Nullable String ogType;
  private @Nullable String ogTitle;
  private @Nullable String ogDescription;
  private @Nullable String ogImage;
  private @Nullable String ogUrl;
  private @Nullable String siteName;
  private @Nullable String twitterCard;
  private @Nullable String twitterSite;
  private final List<HeadTag> extraTags = new ArrayList<>();
  private final List<Object> jsonLd = new ArrayList<>();

  HeadBuilder() {}

  public HeadBuilder title(String value) {
    this.title = value;
    return this;
  }

  public HeadBuilder titleTemplate(String template) {
    this.titleTemplate = template;
    return this;
  }

  public HeadBuilder description(String value) {
    this.description = value;
    return this;
  }

  public HeadBuilder canonicalCurrentUrl(String... keepQueryParams) {
    this.canonicalMode = CanonicalMode.CURRENT_URL;
    this.canonicalUrl = null;
    this.canonicalKeepQuery = List.of(keepQueryParams);
    return this;
  }

  public HeadBuilder canonicalUrl(String url) {
    this.canonicalMode = CanonicalMode.EXPLICIT;
    this.canonicalUrl = url;
    this.canonicalKeepQuery = List.of();
    return this;
  }

  public HeadBuilder noCanonical() {
    this.canonicalMode = CanonicalMode.NONE;
    this.canonicalUrl = null;
    this.canonicalKeepQuery = List.of();
    return this;
  }

  public HeadBuilder robots(String value) {
    this.robots = value;
    return this;
  }

  public HeadBuilder ogType(String value) {
    this.ogType = value;
    return this;
  }

  public HeadBuilder ogTitle(String value) {
    this.ogTitle = value;
    return this;
  }

  public HeadBuilder ogDescription(String value) {
    this.ogDescription = value;
    return this;
  }

  public HeadBuilder ogImage(String value) {
    this.ogImage = value;
    return this;
  }

  public HeadBuilder ogUrl(String value) {
    this.ogUrl = value;
    return this;
  }

  public HeadBuilder siteName(String value) {
    this.siteName = value;
    return this;
  }

  public HeadBuilder twitterCard(String value) {
    this.twitterCard = value;
    return this;
  }

  public HeadBuilder twitterSite(String value) {
    this.twitterSite = value;
    return this;
  }

  public HeadBuilder tag(HeadTag tag) {
    this.extraTags.add(tag);
    return this;
  }

  public HeadBuilder jsonLd(Object structuredData) {
    this.jsonLd.add(structuredData);
    return this;
  }

  public Head build() {
    return new Head(
        title, titleTemplate, description, canonicalMode, canonicalUrl, canonicalKeepQuery, robots,
        ogType, ogTitle, ogDescription, ogImage, ogUrl, siteName, twitterCard, twitterSite,
        extraTags, jsonLd);
  }
}
