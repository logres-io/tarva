package io.belac.larajava.database.auth;

import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.auth.UserProvider;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.KeyType;
import io.belac.larajava.database.model.ModelMeta;
import io.belac.larajava.database.model.Models;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// [UserProvider] backed by a `@Model` table, matching Laravel Go's `auth.ModelUsers[User]`.
public final class ModelUserProvider<U extends Record & Authenticatable> implements UserProvider<U> {

  private final Class<U> modelClass;
  private final ModelMeta<U> meta;
  private final String loginColumn;

  private ModelUserProvider(Class<U> modelClass, String loginColumn) {
    this.modelClass = modelClass;
    this.meta = ModelMeta.of(modelClass);
    this.loginColumn = loginColumn;
  }

  /// Creates a provider looking up users by the `email` column.
  public static <U extends Record & Authenticatable> ModelUserProvider<U> of(Class<U> modelClass) {
    return new ModelUserProvider<>(modelClass, "email");
  }

  /// Creates a provider looking up users by a custom column (for example `username`).
  public static <U extends Record & Authenticatable> ModelUserProvider<U> of(
      Class<U> modelClass, String loginColumn) {
    return new ModelUserProvider<>(modelClass, loginColumn);
  }

  @Override
  public @Nullable U findById(String id) {
    try {
      return Models.query(modelClass).whereEq(meta.keyColumn(), parseKey(id)).first();
    } catch (NotFoundException e) {
      return null;
    }
  }

  @Override
  public @Nullable U findByCredentials(String login) {
    try {
      return Models.query(modelClass).whereEq(loginColumn, login).first();
    } catch (NotFoundException e) {
      return null;
    }
  }

  @Override
  public void updatePassword(U user, String hashedPassword) {
    DB.table(meta.table())
        .whereEq(meta.keyColumn(), parseKey(user.authIdentifier()))
        .update(Values.of("password", hashedPassword));
  }

  @Override
  public void updateRememberToken(U user, @Nullable String token) {
    DB.table(meta.table())
        .whereEq(meta.keyColumn(), parseKey(user.authIdentifier()))
        .update(Values.of("remember_token", token));
  }

  @Override
  public void markEmailAsVerified(U user, Instant verifiedAt) {
    DB.table(meta.table())
        .whereEq(meta.keyColumn(), parseKey(user.authIdentifier()))
        .update(Values.of("email_verified_at", verifiedAt));
  }

  private @Nullable Object parseKey(String id) {
    if (meta.keyType() == KeyType.LONG) {
      try {
        return Long.parseLong(id);
      } catch (NumberFormatException e) {
        return -1L;
      }
    }
    try {
      return UUID.fromString(id);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
