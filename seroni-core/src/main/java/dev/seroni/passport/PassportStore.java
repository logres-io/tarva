package dev.seroni.passport;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Storage SPI for Passport authorization codes, rotating refresh tokens, revoked JTIs, and
/// Personal Access Tokens.
public interface PassportStore {

  void saveAuthCode(AuthCodeRecord code);

  @Nullable AuthCodeRecord consumeAuthCode(String codeHash);

  void saveRefreshToken(RefreshTokenRecord token);

  @Nullable RefreshTokenRecord findRefreshToken(String tokenHash);

  void markRefreshTokenUsed(String tokenHash);

  void revokeRefreshTokenFamily(String familyId);

  void revokeAccessTokenJti(String jti, Instant expiresAt);

  boolean isAccessTokenRevoked(String jti);

  void savePersonalAccessToken(PersonalAccessTokenRecord token);

  @Nullable PersonalAccessTokenRecord findPersonalAccessToken(String id);

  void touchPersonalAccessToken(String id, Instant lastUsedAt);

  void revokePersonalAccessToken(String id);
}
