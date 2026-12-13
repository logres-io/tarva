package io.belac.larajava.database.pagination;

import com.fasterxml.jackson.annotation.JsonValue;
import io.belac.larajava.inertia.ScrollMetadata;
import io.belac.larajava.inertia.Scrollable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// One page of keyset-paginated results from `cursorPaginate`, matching Laravel's JSON shape:
/// `data`, `path`, `per_page`, `next_cursor`, `next_page_url`, `prev_cursor`, `prev_page_url`.
public final class CursorPaginator<T extends @Nullable Object> implements Scrollable {

  private final List<T> items;
  private final int perPage;
  private final String pageName;
  private final @Nullable String currentCursor;
  private final @Nullable Cursor nextCursor;
  private final @Nullable Cursor previousCursor;
  private final PageUrls urls;

  private CursorPaginator(
      List<T> items,
      int perPage,
      String pageName,
      @Nullable String currentCursor,
      @Nullable Cursor nextCursor,
      @Nullable Cursor previousCursor,
      PageUrls urls) {
    this.items = items;
    this.perPage = perPage;
    this.pageName = pageName;
    this.currentCursor = currentCursor;
    this.nextCursor = nextCursor;
    this.previousCursor = previousCursor;
    this.urls = urls;
  }

  public static <T extends @Nullable Object> CursorPaginator<T> of(
      List<T> items,
      CursorPage page,
      @Nullable Cursor nextCursor,
      @Nullable Cursor previousCursor) {
    return new CursorPaginator<>(
        Collections.unmodifiableList(items),
        page.size(),
        page.parameter(),
        page.cursor() != null ? page.cursor().encode() : null,
        nextCursor,
        previousCursor,
        PageUrls.current(page.parameter()));
  }

  @Override
  public ScrollMetadata scrollMetadata() {
    return new ScrollMetadata(
        pageName,
        previousCursor != null ? previousCursor.encode() : null,
        nextCursor != null ? nextCursor.encode() : null,
        currentCursor,
        "data");
  }

  public List<T> items() {
    return items;
  }

  public int perPage() {
    return perPage;
  }

  public @Nullable Cursor nextCursor() {
    return nextCursor;
  }

  public @Nullable Cursor previousCursor() {
    return previousCursor;
  }

  public @Nullable String nextCursorEncoded() {
    return nextCursor == null ? null : nextCursor.encode();
  }

  public @Nullable String previousCursorEncoded() {
    return previousCursor == null ? null : previousCursor.encode();
  }

  public boolean hasMorePages() {
    return nextCursor != null;
  }

  public boolean onFirstPage() {
    return previousCursor == null;
  }

  public String path() {
    return urls.path();
  }

  public @Nullable String nextPageUrl() {
    String encoded = nextCursorEncoded();
    return encoded == null ? null : urls.url(encoded);
  }

  public @Nullable String previousPageUrl() {
    String encoded = previousCursorEncoded();
    return encoded == null ? null : urls.url(encoded);
  }

  public <R extends @Nullable Object> CursorPaginator<R> map(
      Function<? super T, ? extends R> mapper) {
    List<R> mapped = new ArrayList<>(items.size());
    for (T item : items) {
      mapped.add(mapper.apply(item));
    }
    return withItems(mapped);
  }

  public <R extends @Nullable Object> CursorPaginator<R> withItems(List<R> newItems) {
    return new CursorPaginator<>(
        Collections.unmodifiableList(newItems),
        perPage,
        pageName,
        currentCursor,
        nextCursor,
        previousCursor,
        urls);
  }

  public CursorPaginator<T> withQueryString() {
    return new CursorPaginator<>(
        items, perPage, pageName, currentCursor, nextCursor, previousCursor, urls.withQueryString());
  }

  public CursorPaginator<T> appends(Map<String, String> parameters) {
    return new CursorPaginator<>(
        items, perPage, pageName, currentCursor, nextCursor, previousCursor, urls.appends(parameters));
  }

  public CursorPaginator<T> withPath(String path) {
    return new CursorPaginator<>(
        items, perPage, pageName, currentCursor, nextCursor, previousCursor, urls.withPath(path));
  }

  /// Laravel's exact cursor-paginator JSON shape.
  @JsonValue
  public Map<String, @Nullable Object> toMap() {
    String nextEnc = nextCursorEncoded();
    String prevEnc = previousCursorEncoded();
    Map<String, @Nullable Object> map = new LinkedHashMap<>(12);
    map.put("data", items);
    map.put("path", path());
    map.put("per_page", perPage);
    map.put("next_cursor", nextEnc);
    map.put("next_page_url", nextEnc == null ? null : urls.url(nextEnc));
    map.put("prev_cursor", prevEnc);
    map.put("prev_page_url", prevEnc == null ? null : urls.url(prevEnc));
    return map;
  }

  @Override
  public String toString() {
    return "CursorPaginator[" + items.size() + " items, " + perPage + " per page]";
  }
}
