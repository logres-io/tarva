package dev.seroni.database.pagination;

import com.fasterxml.jackson.annotation.JsonValue;
import dev.seroni.inertia.ScrollMetadata;
import dev.seroni.inertia.Scrollable;
import dev.seroni.view.Html;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// One page of results with the total, as `paginate` returns it. Immutable: the `with…`
/// methods return a new paginator.
///
/// ```java
/// Paginator<Post> posts = Models.query(Post.class).latest().paginate(Page.fromRequest(15));
/// return Response.json(posts);
/// ```
///
/// Written as JSON it has Laravel's shape and key order: `current_page`, `data`,
/// `first_page_url`, `from`, `last_page`, `last_page_url`, `links`, `next_page_url`, `path`,
/// `per_page`, `prev_page_url`, `to`, `total`, with explicit `null`s at the ends.
///
/// URLs are the request's path on `APP_URL` (or on `http://` and the `Host` header when
/// `APP_URL` is unset), captured when the paginator is made; outside a request they start at
/// `APP_URL`, or are relative. They carry only the page parameter unless [#withQueryString()]
/// or [#appends(Map)] add more.
public final class Paginator<T extends @Nullable Object> implements Scrollable {

  private static final int ON_EACH_SIDE = 3;

  private final List<T> items;
  private final long total;
  private final Page page;
  private final PageUrls urls;
  private final int onEachSide;

  private Paginator(List<T> items, long total, Page page, PageUrls urls, int onEachSide) {
    this.items = items;
    this.total = total;
    this.page = page;
    this.urls = urls;
    this.onEachSide = onEachSide;
  }

  /// A paginator over `items`, page `page` of `total` rows, with the current request's URLs.
  /// `items` is kept, not copied: pass a list nobody changes.
  public static <T extends @Nullable Object> Paginator<T> of(List<T> items, long total, Page page) {
    if (total < 0) {
      throw new IllegalArgumentException("the total cannot be negative");
    }
    return new Paginator<>(Collections.unmodifiableList(items), total, page,
        PageUrls.current(page.parameter()), ON_EACH_SIDE);
  }

  /// The rows of this page, read-only.
  public List<T> items() {
    return items;
  }

  @Override
  public ScrollMetadata scrollMetadata() {
    int current = page.number();
    int last = (int) Math.max(1L, (total + page.size() - 1L) / page.size());
    Integer prev = current > 1 ? current - 1 : null;
    Integer next = current < last ? current + 1 : null;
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

  /// The number of rows on all pages.
  public long total() {
    return total;
  }

  /// The last page's number; 1 when there are no rows.
  public int lastPage() {
    long pages = (total + page.size() - 1) / page.size();
    return Math.clamp(pages, 1, Integer.MAX_VALUE);
  }

  /// Whether a page follows this one.
  public boolean hasMorePages() {
    return page.number() < lastPage();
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

  /// The next page's URL; null on the last page.
  public @Nullable String nextPageUrl() {
    return hasMorePages() ? urls.url(page.number() + 1) : null;
  }

  /// The links to show, as Laravel lists them: previous, the page window, next. The window
  /// holds every page when there are few; otherwise the first two pages, [#onEachSide(int)]
  /// pages each side of the current one and the last two, with a `...` entry for each gap
  /// (near either end, the pages there are shown in one run instead, so the number of links
  /// stays the same as the current page moves).
  public List<PageLink> links() {
    int current = page.number();
    int last = lastPage();
    List<PageLink> links = new ArrayList<>(onEachSide * 2 + 11);
    links.add(new PageLink(
        previousPageUrl(), "&laquo; Previous", current > 1 ? current - 1 : null, false));
    if (last < onEachSide * 2 + 8) {
      pages(links, 1, last);
    } else {
      int window = onEachSide + 4;
      if (current <= window) {
        pages(links, 1, window + onEachSide);
        gap(links);
        pages(links, last - 1, last);
      } else if (current > last - window) {
        pages(links, 1, 2);
        gap(links);
        pages(links, last - (window + onEachSide - 1), last);
      } else {
        pages(links, 1, 2);
        gap(links);
        pages(links, current - onEachSide, current + onEachSide);
        gap(links);
        pages(links, last - 1, last);
      }
    }
    links.add(new PageLink(
        nextPageUrl(), "Next &raquo;", hasMorePages() ? current + 1 : null, false));
    return links;
  }

  private void pages(List<PageLink> links, int first, int last) {
    for (int n = first; n <= last; n++) {
      links.add(new PageLink(urls.url(n), Integer.toString(n), n, n == page.number()));
    }
  }

  private static void gap(List<PageLink> links) {
    links.add(new PageLink(null, "...", null, false));
  }

  /// This paginator with `n` pages each side of the current one in [#links()] (default 3).
  public Paginator<T> onEachSide(int n) {
    if (n < 0) {
      throw new IllegalArgumentException("onEachSide cannot be negative");
    }
    return new Paginator<>(items, total, page, urls, n);
  }

  /// This page with each item mapped.
  public <R extends @Nullable Object> Paginator<R> map(Function<? super T, ? extends R> mapper) {
    List<R> mapped = new ArrayList<>(items.size());
    for (T item : items) {
      mapped.add(mapper.apply(item));
    }
    return withItems(mapped);
  }

  /// This page with other items in place of its own, such as the same models with their
  /// relationships loaded. The total and the URLs stay; `items` is kept, not copied.
  public <R extends @Nullable Object> Paginator<R> withItems(List<R> items) {
    return new Paginator<>(Collections.unmodifiableList(items), total, page, urls, onEachSide);
  }

  /// This paginator with URLs that keep the request's query string (except the page number).
  public Paginator<T> withQueryString() {
    return new Paginator<>(items, total, page, urls.withQueryString(), onEachSide);
  }

  /// This paginator with URLs carrying `parameters` too; empty values are left out.
  public Paginator<T> appends(Map<String, String> parameters) {
    return new Paginator<>(items, total, page, urls.appends(parameters), onEachSide);
  }

  /// This paginator with URLs on `path`: a full URL as it is, or a path after `APP_URL` (or
  /// the request's host).
  public Paginator<T> withPath(String path) {
    return new Paginator<>(items, total, page, urls.withPath(path), onEachSide);
  }

  /// Renders accessible HTML pagination links (`<nav aria-label="Pagination">...</nav>`).
  public Html linksHtml() {
    StringBuilder sb = new StringBuilder(512);
    sb.append("<nav aria-label=\"Pagination\"><ul class=\"pagination\">");
    for (PageLink link : links()) {
      if (link.active()) {
        sb.append("<li class=\"active\" aria-current=\"page\"><span>")
            .append(link.label())
            .append("</span></li>");
      } else if (link.url() == null) {
        sb.append("<li class=\"disabled\" aria-disabled=\"true\"><span>")
            .append(link.label())
            .append("</span></li>");
      } else {
        sb.append("<li><a href=\"")
            .append(Html.escape(link.url()))
            .append("\">")
            .append(link.label())
            .append("</a></li>");
      }
    }
    sb.append("</ul></nav>");
    return Html.raw(sb.toString());
  }

  /// The JSON form, in Laravel's key order; the JSON mapper writes this map, nulls included.
  @JsonValue
  public Map<String, @Nullable Object> toMap() {
    Map<String, @Nullable Object> map = new LinkedHashMap<>(20);
    map.put("current_page", page.number());
    map.put("data", items);
    map.put("first_page_url", url(1));
    map.put("from", from());
    map.put("last_page", lastPage());
    map.put("last_page_url", url(lastPage()));
    map.put("links", links());
    map.put("next_page_url", nextPageUrl());
    map.put("path", path());
    map.put("per_page", page.size());
    map.put("prev_page_url", previousPageUrl());
    map.put("to", to());
    map.put("total", total);
    return map;
  }

  /// The page numbers only, never the items.
  @Override
  public String toString() {
    return "Paginator[page " + page.number() + " of " + lastPage() + ", " + page.size()
        + " per page, " + total + " in all]";
  }
}
