package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// One component of every supported type, and no rules: binding alone checks it.
@ValueBased
@Input
public record AllTypes(
    String text,
    long count,
    int small,
    double ratio,
    boolean flag,
    Long boxed,
    @Nullable Integer maybeInt,
    @Nullable Boolean maybeFlag,
    BigDecimal price,
    Instant at,
    LocalDate on,
    UUID id,
    Mood mood,
    List<String> tags,
    List<Long> numbers,
    @Nullable List<Mood> moods,
    Sometimes<String> nick,
    Sometimes<@Nullable String> note,
    Sometimes<List<Integer>> scores,
    @Field("e-mail") @Nullable String email)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.none();
  }
}
