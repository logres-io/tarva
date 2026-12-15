package dev.tarva.database.query;

import dev.tarva.ValueBased;

/// One `union` or `union all` arm attached to a [Query].
@ValueBased
record UnionClause(SqlBuilder sql, boolean all) {}
