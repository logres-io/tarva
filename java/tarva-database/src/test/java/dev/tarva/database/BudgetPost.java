package dev.tarva.database;

import dev.tarva.ValueBased;
import dev.tarva.database.model.Model;

/// A row of `budget_posts` as a model, for [QueryAllocationBudgetTest].
@ValueBased
@Model(table = "budget_posts")
public record BudgetPost(long id, long userId, String title, long votes) {}
