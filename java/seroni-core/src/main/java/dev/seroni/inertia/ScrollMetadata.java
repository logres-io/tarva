package dev.seroni.inertia;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// Pagination metadata emitted under Inertia v3's `scrollProps` key for infinite scroll props.
@ValueBased
public record ScrollMetadata(
    String pageName,
    @Nullable Object previousPage,
    @Nullable Object nextPage,
    @Nullable Object currentPage,
    String wrapper) {

  public ScrollMetadata(
      String pageName,
      @Nullable Object previousPage,
      @Nullable Object nextPage,
      @Nullable Object currentPage) {
    this(pageName, previousPage, nextPage, currentPage, "data");
  }
}
