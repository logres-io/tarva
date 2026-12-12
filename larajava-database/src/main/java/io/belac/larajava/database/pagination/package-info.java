/// Pages of query results with the links to other pages, like Laravel's paginators:
/// `DB.table("posts").latest().paginate(Post.class, Page.fromRequest(15))`.
///
/// A [io.belac.larajava.database.pagination.Paginator] knows the total and renders Laravel's
/// JSON with its page links; a [io.belac.larajava.database.pagination.SimplePaginator] only knows
/// whether another page follows, and costs one query instead of two.
@NullMarked
package io.belac.larajava.database.pagination;

import org.jspecify.annotations.NullMarked;
