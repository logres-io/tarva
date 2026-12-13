package io.belac.larajava.database.query;

import io.belac.larajava.ValueBased;

/// One `union` or `union all` arm attached to a [Query].
@ValueBased
record UnionClause(SqlBuilder sql, boolean all) {}
