package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;

@ValueBased
@QueryInput
public record RequiredFilterQuery(
    long teamId,
    @Default("1") int page) {}
