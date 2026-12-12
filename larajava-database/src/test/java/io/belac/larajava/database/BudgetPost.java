package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import io.belac.larajava.database.model.Model;

/// A row of `budget_posts` as a model, for [QueryAllocationBudgetTest].
@ValueBased
@Model(table = "budget_posts")
public record BudgetPost(long id, long userId, String title, long votes) {}
