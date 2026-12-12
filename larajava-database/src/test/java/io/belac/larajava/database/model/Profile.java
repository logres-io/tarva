package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/// A user's profile: the has-one side of [User#profile()].
@ValueBased
@Model
public record Profile(
    long id,
    long userId,
    @Nullable String bio,
    @Nullable LocalDate birthday,
    @BelongsTo @Nullable User user) {}
