package dev.seroni.passport;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory [PassportStore] for tests and single-node deployments.
public final class MemoryPassportStore implements PassportStore {

  private final ConcurrentHashMap<String, AuthCodeRecord> authCodes = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, RefreshTokenRecord> refreshTokens = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Instant> revokedJtis = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, PersonalAccessTokenRecord> pats = new ConcurrentHashMap<>();

  @Override
  public void saveAuthCode(AuthCodeRecord code) {
    authCodes.put(code.codeHash(), code);
  }

  @Override
  public @Nullable AuthCodeRecord consumeAuthCode(String codeHash) {
    return authCodes.remove(codeHash);
  }

  @Override
  public void saveRefreshToken(RefreshTokenRecord token) {
    refreshTokens.put(token.tokenHash(), token);
  }

  @Override
  public @Nullable RefreshTokenRecord findRefreshToken(String tokenHash) {
    return refreshTokens.get(tokenHash);
  }

  @Override
  public void markRefreshTokenUsed(String tokenHash) {
    refreshTokens.computeIfPresent(
        tokenHash,
        (k, t) -> new RefreshTokenRecord(
            t.tokenHash(), t.familyId(), t.clientId(), t.subject(), t.principalType(),
            t.tenantId(), t.scopes(), t.roles(), t.expiresAt(), true, t.revoked()));
  }

  @Override
  public void revokeRefreshTokenFamily(String familyId) {
    for (Map.Entry<String, RefreshTokenRecord> e : refreshTokens.entrySet()) {
      RefreshTokenRecord t = e.getValue();
      if (t.familyId().equals(familyId)) {
        refreshTokens.put(
            e.getKey(),
            new RefreshTokenRecord(
                t.tokenHash(), t.familyId(), t.clientId(), t.subject(), t.principalType(),
                t.tenantId(), t.scopes(), t.roles(), t.expiresAt(), t.used(), true));
      }
    }
  }

  @Override
  public void revokeAccessTokenJti(String jti, Instant expiresAt) {
    revokedJtis.put(jti, expiresAt);
  }

  @Override
  public boolean isAccessTokenRevoked(String jti) {
    return revokedJtis.containsKey(jti);
  }

  @Override
  public void savePersonalAccessToken(PersonalAccessTokenRecord token) {
    pats.put(token.id(), token);
  }

  @Override
  public @Nullable PersonalAccessTokenRecord findPersonalAccessToken(String id) {
    return pats.get(id);
  }

  @Override
  public void touchPersonalAccessToken(String id, Instant lastUsedAt) {
    pats.computeIfPresent(
        id,
        (k, t) -> new PersonalAccessTokenRecord(
            t.id(), t.name(), t.tokenHash(), t.subject(), t.principalType(),
            t.tenantId(), t.abilities(), t.roles(), t.expiresAt(), lastUsedAt, t.createdAt()));
  }

  @Override
  public void revokePersonalAccessToken(String id) {
    pats.remove(id);
  }
}
