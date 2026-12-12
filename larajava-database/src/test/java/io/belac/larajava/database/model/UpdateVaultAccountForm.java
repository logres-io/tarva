package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.Fill;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rules;
import io.belac.larajava.validation.Sometimes;
import io.belac.larajava.validation.Transform;
import io.belac.larajava.validation.TransformKind;
import org.jspecify.annotations.Nullable;

@ValueBased
@Input(fills = VaultAccount.class)
public record UpdateVaultAccountForm(
    @Transform(TransformKind.SQUISH) Sometimes<String> displayName,
    Sometimes<@Nullable String> note,
    @Fill(skip = true) Sometimes<String> auditReason)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of();
  }
}
