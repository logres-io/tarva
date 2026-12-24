package dev.tarva.database.auth;

import dev.tarva.auth.Authenticatable;
import dev.tarva.database.model.Model;
import dev.tarva.database.model.UlidKey;
import org.jspecify.annotations.Nullable;

/// A user with a ULID key, for [ModelUserProviderTest].
@Model(table = "ulid_users")
public record UlidUser(
    @UlidKey @Nullable String id, String email, String password, @Nullable String rememberToken)
    implements Authenticatable {

  @Override
  public String authIdentifier() {
    return id == null ? "" : id;
  }

  @Override
  public String authPassword() {
    return password;
  }

  @Override
  public @Nullable String authRememberToken() {
    return rememberToken;
  }
}
