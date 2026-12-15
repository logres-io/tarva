package dev.tarva.validation;

import dev.tarva.ValueBased;

@ValueBased
@QueryInput
public record RequiredFilterQuery(
    long teamId,
    @Default("1") int page) {}
