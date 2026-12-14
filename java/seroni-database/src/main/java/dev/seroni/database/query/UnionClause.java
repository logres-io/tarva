package dev.seroni.database.query;

import dev.seroni.ValueBased;

/// One `union` or `union all` arm attached to a [Query].
@ValueBased
record UnionClause(SqlBuilder sql, boolean all) {}
