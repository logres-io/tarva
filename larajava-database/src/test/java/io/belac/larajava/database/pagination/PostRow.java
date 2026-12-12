package io.belac.larajava.database.pagination;

import io.belac.larajava.ValueBased;

/// A row of the `posts` table in [QueryPaginationTest].
@ValueBased
record PostRow(long id, long userId, String title) {}
