package dev.seroni.database.validation;

import dev.seroni.ValueBased;
import dev.seroni.database.model.Model;
import org.jspecify.annotations.Nullable;

/// A model for the database rules.
@ValueBased
@Model
public record Member(long id, String email, String name, @Nullable Long teamId) {}
