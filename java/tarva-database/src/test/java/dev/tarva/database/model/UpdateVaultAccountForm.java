package dev.tarva.database.model;

import dev.tarva.ValueBased;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.Fill;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;
import dev.tarva.validation.Sometimes;
import dev.tarva.validation.Transform;
import dev.tarva.validation.TransformKind;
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
