package io.belac.larajava.head;

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.view.Html;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Server-rendered HTML `<head>` metadata (title, description, canonical link, Open Graph, Twitter
/// Card, extra tags, and JSON-LD structured data), matching Laravel's `head` package.
@ValueBased
public record Head(
    @Nullable String title,
    @Nullable String titleTemplate,
    @Nullable String description,
    @Nullable CanonicalMode canonicalMode,
    @Nullable String canonicalUrl,
    List<String> canonicalKeepQuery,
    @Nullable String robots,
    @Nullable String ogType,
    @Nullable String ogTitle,
    @Nullable String ogDescription,
    @Nullable String ogImage,
    @Nullable String ogUrl,
    @Nullable String siteName,
    @Nullable String twitterCard,
    @Nullable String twitterSite,
    List<HeadTag> extraTags,
    List<Object> jsonLd) {

  static final String REQUEST_ATTR = "larajava.head";

  private static final Head EMPTY = new Head(
      null, null, null, null, null, List.of(), null,
      null, null, null, null, null, null, null, null, List.of(), List.of());

  public Head {
    canonicalKeepQuery = List.copyOf(canonicalKeepQuery);
    extraTags = List.copyOf(extraTags);
    jsonLd = List.copyOf(jsonLd);
  }

  public static Head empty() {
    return EMPTY;
  }

  public static HeadBuilder builder() {
    return new HeadBuilder();
  }

  /// Combines this head metadata with `override`: non-null fields in `override` win, and lists
  /// append.
  public Head combine(Head override) {
    List<HeadTag> mergedTags = extraTags.isEmpty() ? override.extraTags
        : override.extraTags.isEmpty() ? extraTags : concat(extraTags, override.extraTags);
    List<Object> mergedLd = jsonLd.isEmpty() ? override.jsonLd
        : override.jsonLd.isEmpty() ? jsonLd : concat(jsonLd, override.jsonLd);
    return new Head(
        override.title != null ? override.title : title,
        override.titleTemplate != null ? override.titleTemplate : titleTemplate,
        override.description != null ? override.description : description,
        override.canonicalMode != null ? override.canonicalMode : canonicalMode,
        override.canonicalUrl != null ? override.canonicalUrl : canonicalUrl,
        override.canonicalMode != null ? override.canonicalKeepQuery : canonicalKeepQuery,
        override.robots != null ? override.robots : robots,
        override.ogType != null ? override.ogType : ogType,
        override.ogTitle != null ? override.ogTitle : ogTitle,
        override.ogDescription != null ? override.ogDescription : ogDescription,
        override.ogImage != null ? override.ogImage : ogImage,
        override.ogUrl != null ? override.ogUrl : ogUrl,
        override.siteName != null ? override.siteName : siteName,
        override.twitterCard != null ? override.twitterCard : twitterCard,
        override.twitterSite != null ? override.twitterSite : twitterSite,
        mergedTags,
        mergedLd);
  }

  /// Merges `head` onto the current request's head metadata.
  public static void merge(Head head) {
    Head existing = (Head) Current.attribute(REQUEST_ATTR);
    Current.setAttribute(REQUEST_ATTR, existing == null ? head : existing.combine(head));
  }

  /// Shortcut for merging a title onto the current request's head metadata.
  public static void setTitle(String title) {
    merge(builder().title(title).build());
  }

  /// The merged head metadata for the current request (app defaults + request merges).
  public static Head current() {
    Head defaults = HeadConfig.KEY.isBound() ? HeadConfig.KEY.get().defaults() : EMPTY;
    Head request = (Head) Current.attribute(REQUEST_ATTR);
    return request == null ? defaults : defaults.combine(request);
  }

  /// Renders the current request's `<head>` tags as trusted [Html].
  public static Html render() {
    return render(null);
  }

  /// Renders the current request's `<head>` tags with an optional layout/view title override.
  public static Html render(@Nullable String titleOverride) {
    return HeadRenderer.render(current(), titleOverride);
  }

  /// The current request's `<head>` tags one by one, each marked with a `data-inertia` key so
  /// Inertia's client can replace it on the next visit. Sent to Inertia pages as their `head`
  /// prop.
  public static List<String> tags() {
    return HeadRenderer.tags(current(), null).keyed();
  }

  private static <E> List<E> concat(List<E> a, List<E> b) {
    List<E> out = new ArrayList<>(a.size() + b.size());
    out.addAll(a);
    out.addAll(b);
    return List.copyOf(out);
  }
}
