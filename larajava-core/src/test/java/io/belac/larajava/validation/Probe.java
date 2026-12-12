package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// An input whose rules are whatever the test binds to [#RULES], for checking one rule at a
/// time. Every component is optional, so binding adds no messages of its own.
@ValueBased
@Input
public record Probe(
    @Nullable String name,
    @Nullable Long count,
    @Nullable Double amount,
    @Nullable List<String> tags,
    @Nullable List<Long> scores,
    @Nullable String password,
    @Nullable LocalDate startsOn,
    @Nullable LocalDate endsOn,
    @Nullable Instant at,
    @Nullable Long low,
    @Nullable Long high,
    @Nullable Author author,
    @Nullable List<LineItem> items,
    Sometimes<String> nickname,
    @Nullable Boolean terms)
    implements FormRequest {

  /// The rules of the probe being run.
  static final ScopedValue<Rules> RULES = ScopedValue.newInstance();

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return RULES.get();
  }
}
