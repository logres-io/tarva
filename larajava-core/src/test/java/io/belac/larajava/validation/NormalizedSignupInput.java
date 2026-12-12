package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.util.List;

@ValueBased
@Input
public record NormalizedSignupInput(
    @Transform({TransformKind.LOWERCASE, TransformKind.TRIM}) String email,
    @Transform(TransformKind.SQUISH) String bio,
    @Transform(TransformKind.UPPERCASE) List<String> tags)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        Rule.field(NormalizedSignupInput_.EMAIL, Rule.in("ada@example.com", "grace@example.com")),
        Rule.field(NormalizedSignupInput_.BIO, Rule.max(13)),
        Rule.field(NormalizedSignupInput_.TAGS + ".*", Rule.in("JAVA", "RUST", "GO")));
  }
}
