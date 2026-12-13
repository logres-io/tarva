package io.belac.larajava.inertia;

/// Implemented by paginators (such as `Paginator` and `CursorPaginator`) so [Inertia#scroll] can
/// automatically emit Inertia v3 `scrollProps` metadata without coupling `larajava-core` to
/// `larajava-database`.
public interface Scrollable {

  ScrollMetadata scrollMetadata();
}
