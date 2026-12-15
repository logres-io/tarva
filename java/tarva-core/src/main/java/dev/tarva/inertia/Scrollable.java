package dev.tarva.inertia;

/// Implemented by paginators (such as `Paginator` and `CursorPaginator`) so [Inertia#scroll] can
/// automatically emit Inertia v3 `scrollProps` metadata without coupling `tarva-core` to
/// `tarva-database`.
public interface Scrollable {

  ScrollMetadata scrollMetadata();
}
