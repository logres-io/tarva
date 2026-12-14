package dev.seroni.database.pagination;

import dev.seroni.ValueBased;

/// A row of the `posts` table in [QueryPaginationTest].
@ValueBased
record PostRow(long id, long userId, String title) {}
