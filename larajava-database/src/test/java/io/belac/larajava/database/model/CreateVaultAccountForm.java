package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.Fill;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rule;
import io.belac.larajava.validation.Rules;
import io.belac.larajava.validation.Transform;
import io.belac.larajava.validation.TransformKind;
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
