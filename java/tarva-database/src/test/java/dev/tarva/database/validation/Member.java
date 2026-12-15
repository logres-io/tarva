package dev.tarva.database.validation;

import dev.tarva.ValueBased;
import dev.tarva.database.model.Model;
import org.jspecify.annotations.Nullable;

/// A model for the database rules.
@ValueBased
@Model
public record Member(long id, String email, String name, @Nullable Long teamId) {}
