package dev.seroni.validation;

import dev.seroni.ValueBased;

@ValueBased
@QueryInput
public record RequiredFilterQuery(
    long teamId,
    @Default("1") int page) {}
