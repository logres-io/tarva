package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

@ValueBased
@QueryInput
public record IssueFilterQuery(
    @Default("OPEN") IssueStatus status,
    @Nullable Long assignee,
    @Default("1") int page,
    @Default("false") boolean archived,
    @Transform({TransformKind.LOWERCASE, TransformKind.SQUISH}) @Nullable String search,
    List<Long> labels) {}
