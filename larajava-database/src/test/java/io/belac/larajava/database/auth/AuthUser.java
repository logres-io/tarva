package io.belac.larajava.database.auth;

import io.belac.larajava.auth.MustVerifyEmail;
import io.belac.larajava.database.model.Model;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Sample `@Model` user record implementing [MustVerifyEmail] for [ModelUserProviderTest].
@Model
public record AuthUser(
    long id,
    String name,
    String email,
    String password,
    @Nullable String rememberToken,
    @Nullable Instant emailVerifiedAt,
    Instant createdAt,
    Instant updatedAt) implements MustVerifyEmail {

  @Override
  public String authIdentifier() {
    return Long.toString(id);
  }

  @Override
  public String authPassword() {
    return password;
  }

  @Override
  public @Nullable String authRememberToken() {
    return rememberToken;
  }

  @Override
  public boolean hasVerifiedEmail() {
    return emailVerifiedAt != null;
  }

  @Override
  public String emailForVerification() {
    return email;
  }
}
