package io.belac.larajava.database.validation;

import io.belac.larajava.ValueBased;
import io.belac.larajava.database.model.Model;
import org.jspecify.annotations.Nullable;

/// A model for the database rules.
@ValueBased
@Model
public record Member(long id, String email, String name, @Nullable Long teamId) {}
