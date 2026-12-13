package dev.seroni.database.model;

import dev.seroni.ValueBased;
import dev.seroni.validation.Authorization;
import dev.seroni.validation.Fill;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rule;
import dev.seroni.validation.Rules;
import dev.seroni.validation.Transform;
import dev.seroni.validation.TransformKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

@ValueBased
@Input(fills = VaultAccount.class)
public record CreateVaultAccountForm(
    @Transform({TransformKind.LOWERCASE, TransformKind.TRIM}) String email,
    @Fill(column = "display_name") @Transform(TransformKind.SQUISH) String name,
    long score,
    long threshold,
    @Nullable String note,
    @Fill(skip = true) List<String> inviteTags)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        Rule.field(CreateVaultAccountForm_.EMAIL, Rule.email()),
        Rule.field(CreateVaultAccountForm_.NAME, Rule.required()));
  }
}
