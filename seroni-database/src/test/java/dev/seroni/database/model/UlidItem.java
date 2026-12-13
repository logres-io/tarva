package dev.seroni.database.model;

import org.jspecify.annotations.Nullable;

@Model(table = "ulid_items")
public record UlidItem(@UlidKey @Nullable String id, String label) {}
