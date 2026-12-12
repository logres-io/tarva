package io.belac.larajava.auth;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Sample user record for [AuthAndPoliciesTest].
record TestUser(
    long id,
    String name,
    String email,
    String password,
    boolean admin,
    @Nullable String rememberToken,
    @Nullable Instant emailVerifiedAt) implements MustVerifyEmail {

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

  TestUser withPassword(String newPassword) {
    return new TestUser(id, name, email, newPassword, admin, rememberToken, emailVerifiedAt);
  }

  TestUser withRememberToken(@Nullable String token) {
    return new TestUser(id, name, email, password, admin, token, emailVerifiedAt);
  }

  TestUser withEmailVerifiedAt(@Nullable Instant verifiedAt) {
    return new TestUser(id, name, email, password, admin, rememberToken, verifiedAt);
  }
}
