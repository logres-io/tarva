package dev.seroni.inertia;

/// Implemented by paginators (such as `Paginator` and `CursorPaginator`) so [Inertia#scroll] can
/// automatically emit Inertia v3 `scrollProps` metadata without coupling `seroni-core` to
/// `seroni-database`.
public interface Scrollable {

  ScrollMetadata scrollMetadata();
}
