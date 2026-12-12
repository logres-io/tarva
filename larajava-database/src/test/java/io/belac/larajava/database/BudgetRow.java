package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

/// A row of `budget_posts` as a plain record, for [QueryAllocationBudgetTest].
@ValueBased
record BudgetRow(long id, long userId, String title, long votes) {}
