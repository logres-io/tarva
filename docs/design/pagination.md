# Design: pagination

Package `io.belac.larajava.database.pagination` in `larajava-database`. Reference: Laravel Go's
Pagination docs. House rules and verification are in [database.md](database.md).

| Laravel Go | Larajava |
|---|---|
| `r.Page(15)` | `Page.fromRequest(15)` (reads `Current.request()`, query parameter `page`) |
| `r.PageNamed("users", 15)` | `Page.fromRequest("users", 15)` |
| `pagination.Page{Number: 2, Size: 15}` | `Page.of(2, 15)` |
| `db.Table("subscribers").OrderBy("email").Paginate[Subscriber](r, r.Page(15))` | `DB.table("subscribers").orderBy("email").paginate(Subscriber.class, Page.fromRequest(15))` |
| `model.Query[models.Post]()…Paginate(r, r.Page(15))` | `Models.query(Post.class)…paginate(Page.fromRequest(15))` |
| `SimplePaginate` | `simplePaginate` |
| `pagination.New(items, total, page)` | `Paginator.of(items, total, page)` |

## Types

- `Page`: `@ValueBased` record `(int number, int size, String parameter)`. `number` starts at 1;
  a missing, non-numeric or below-1 `page` parameter reads as 1. `offset()` is
  `(number - 1) * size`. `size` must be 1 or more.
- `Paginator<T>` (immutable): `items()`, `perPage()`, `currentPage()`, `total()`, `lastPage()`
  (at least 1), `hasMorePages()`, `from()` / `to()` (1-based row numbers, null when the page is
  empty), `previousPageUrl()` / `nextPageUrl()` (null at the ends), `url(page)`, `links()`,
  `onEachSide(n)`, `map(Function)`, `withQueryString()`, `appends(Map<String, String>)`,
  `withPath(path)`. The last five return a new paginator.
- `SimplePaginator<T>`: the same without `total`, `lastPage` and `links`; it reads one extra row
  to know whether there is a next page, and runs no count query.
- `PageLink`: `@ValueBased` record `(@Nullable String url, String label, @Nullable Integer page,
  boolean active)`.

## Queries

`Query.paginate(Class<T>|RowMapper<T>, Page)` runs the count (through the builder's own `count`,
so grouping and distinct are handled) and then the page query with `limit`/`offset`; when the
count is zero it skips the second query. `Query.simplePaginate(...)` runs one query with
`limit size + 1`. `ModelQuery.paginate(Page)` and `simplePaginate(Page)` do the same and apply
eager loads to the page's items only.

## URLs

The base is the current request's path on the app's URL: `APP_URL` when set, otherwise
`http://` plus the request's `Host` header. Outside a request the base is `APP_URL` or empty,
and `withPath` sets it. By default a URL carries only the page parameter; `withQueryString()`
keeps the request's whole query string; `appends` adds chosen parameters (empty values
dropped). Values are encoded.

## JSON

Returning a paginator from `Response.json(...)` gives exactly Laravel's shape, in this key
order: `current_page`, `data`, `first_page_url`, `from`, `last_page`, `last_page_url`, `links`,
`next_page_url`, `path`, `per_page`, `prev_page_url`, `to`, `total`. `links` holds a previous
entry (`&laquo; Previous`), the page window, and a next entry (`Next &raquo;`); the window is
the first two pages, `onEachSide` pages (default 3) around the current one, and the last two,
with `{"url": null, "label": "...", "page": null, "active": false}` for gaps. `SimplePaginator`
omits `last_page`, `last_page_url`, `links` and `total`, and adds `current_page_url`.

## Not in this slice

Cursor pagination (`CursorPaginate`, `ParseCursor`), HTML rendering of links.
