package dev.tarva.database.model;

import dev.tarva.ValueBased;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.Fill;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rule;
import dev.tarva.validation.Rules;
import dev.tarva.validation.Transform;
import dev.tarva.validation.TransformKind;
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
