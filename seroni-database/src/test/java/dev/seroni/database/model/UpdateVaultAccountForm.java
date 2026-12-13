package dev.seroni.database.model;

import dev.seroni.ValueBased;
import dev.seroni.validation.Authorization;
import dev.seroni.validation.Fill;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rules;
import dev.seroni.validation.Sometimes;
import dev.seroni.validation.Transform;
import dev.seroni.validation.TransformKind;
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
