package dev.tarva.database.pagination;

import dev.tarva.ValueBased;

/// A row of the `posts` table in [QueryPaginationTest].
@ValueBased
record PostRow(long id, long userId, String title) {}
