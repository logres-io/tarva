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

/// One page of results without the total, as `simplePaginate` returns it: it knows only
/// whether another page follows, which costs one query (reading one row more than the page)
/// instead of a count and a query. Immutable: the `with…` methods return a new paginator.
///
/// Written as JSON it has Laravel's shape and key order: `current_page`, `current_page_url`,
/// `data`, `first_page_url`, `from`, `next_page_url`, `path`, `per_page`, `prev_page_url`,
/// `to`. URLs are built as [Paginator]'s are.
public final class SimplePaginator<T extends @Nullable Object> implements Scrollable {

  private final List<T> items;
  private final boolean hasMore;
  private final Page page;
  private final PageUrls urls;

  private SimplePaginator(List<T> items, boolean hasMore, Page page, PageUrls urls) {
    this.items = items;
    this.hasMore = hasMore;
    this.page = page;
    this.urls = urls;
  }

  /// A paginator over `items`, page `page`, followed by another page when `hasMore`, with the
  /// current request's URLs. `items` is kept, not copied: pass a list nobody changes.
  public static <T extends @Nullable Object> SimplePaginator<T> of(
      List<T> items, boolean hasMore, Page page) {
    return new SimplePaginator<>(Collections.unmodifiableList(items), hasMore, page,
        PageUrls.current(page.parameter()));
  }

  /// The rows of this page, read-only.
  public List<T> items() {
    return items;
  }

  @Override
  public ScrollMetadata scrollMetadata() {
    int current = page.number();
    Integer prev = current > 1 ? current - 1 : null;
    Integer next = hasMore ? current + 1 : null;
    return new ScrollMetadata(page.parameter(), prev, next, current, "data");
  }

  /// The rows per page.
  public int perPage() {
    return page.size();
  }

  /// This page's number, from 1.
  public int currentPage() {
    return page.number();
  }

  /// Whether a page follows this one.
  public boolean hasMorePages() {
    return hasMore;
  }

  /// The 1-based number of this page's first row; null when the page is empty.
  public @Nullable Long from() {
    return items.isEmpty() ? null : page.offset() + 1;
  }

  /// The 1-based number of this page's last row; null when the page is empty.
  public @Nullable Long to() {
    return items.isEmpty() ? null : page.offset() + items.size();
  }

  /// This page's URL without a query string.
  public String path() {
    return urls.path();
  }

  /// The URL of page `number`; a number below 1 means page 1.
  public String url(int number) {
    return urls.url(Math.max(number, 1));
  }

  /// The previous page's URL; null on the first page.
  public @Nullable String previousPageUrl() {
    return page.number() > 1 ? urls.url(page.number() - 1) : null;
  }

  /// The next page's URL; null when no page follows.
  public @Nullable String nextPageUrl() {
    return hasMore ? urls.url(page.number() + 1) : null;
  }

  /// This page with each item mapped.
  public <R extends @Nullable Object> SimplePaginator<R> map(
      Function<? super T, ? extends R> mapper) {
    List<R> mapped = new ArrayList<>(items.size());
    for (T item : items) {
      mapped.add(mapper.apply(item));
    }
    return withItems(mapped);
  }

  /// This page with other items in place of its own, such as the same models with their
  /// relationships loaded. `items` is kept, not copied.
  public <R extends @Nullable Object> SimplePaginator<R> withItems(List<R> items) {
    return new SimplePaginator<>(Collections.unmodifiableList(items), hasMore, page, urls);
  }

  /// This paginator with URLs that keep the request's query string (except the page number).
  public SimplePaginator<T> withQueryString() {
    return new SimplePaginator<>(items, hasMore, page, urls.withQueryString());
  }

  /// This paginator with URLs carrying `parameters` too; empty values are left out.
  public SimplePaginator<T> appends(Map<String, String> parameters) {
    return new SimplePaginator<>(items, hasMore, page, urls.appends(parameters));
  }

  /// This paginator with URLs on `path`: a full URL as it is, or a path after `APP_URL` (or
  /// the request's host).
  public SimplePaginator<T> withPath(String path) {
    return new SimplePaginator<>(items, hasMore, page, urls.withPath(path));
  }

  /// The JSON form, in Laravel's key order; the JSON mapper writes this map, nulls included.
  @JsonValue
  public Map<String, @Nullable Object> toMap() {
    Map<String, @Nullable Object> map = new LinkedHashMap<>(16);
    map.put("current_page", page.number());
    map.put("current_page_url", url(page.number()));
    map.put("data", items);
    map.put("first_page_url", url(1));
    map.put("from", from());
    map.put("next_page_url", nextPageUrl());
    map.put("path", path());
    map.put("per_page", page.size());
    map.put("prev_page_url", previousPageUrl());
    map.put("to", to());
    return map;
  }

  /// The page numbers only, never the items.
  @Override
  public String toString() {
    return "SimplePaginator[page " + page.number() + ", " + page.size() + " per page"
        + (hasMore ? ", more follow]" : ", the last]");
  }
}
