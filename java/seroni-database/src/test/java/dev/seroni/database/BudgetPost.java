package dev.seroni.database;

import dev.seroni.ValueBased;
import dev.seroni.database.model.Model;

/// A row of `budget_posts` as a model, for [QueryAllocationBudgetTest].
@ValueBased
@Model(table = "budget_posts")
public record BudgetPost(long id, long userId, String title, long votes) {}
