package dev.tarva.database;

import dev.tarva.ValueBased;

/// A row of `budget_posts` as a plain record, for [QueryAllocationBudgetTest].
@ValueBased
record BudgetRow(long id, long userId, String title, long votes) {}
