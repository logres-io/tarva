package io.belac.larajava.auth;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// In-memory [UserProvider] for [AuthAndPoliciesTest].
final class InMemoryUserProvider implements UserProvider<TestUser> {

  private final Map<String, TestUser> byId = new ConcurrentHashMap<>();

  void save(TestUser user) {
    byId.put(user.authIdentifier(), user);
  }

  @Override
  public @Nullable TestUser findById(String id) {
    return byId.get(id);
  }

  @Override
  public @Nullable TestUser findByCredentials(String login) {
    for (TestUser u : byId.values()) {
      if (u.email().equalsIgnoreCase(login)) {
        return u;
      }
    }
    return null;
  }

  @Override
  public void updatePassword(TestUser user, String hashedPassword) {
    byId.computeIfPresent(user.authIdentifier(), (k, u) -> u.withPassword(hashedPassword));
  }

  @Override
  public void updateRememberToken(TestUser user, @Nullable String token) {
    byId.computeIfPresent(user.authIdentifier(), (k, u) -> u.withRememberToken(token));
  }

  @Override
  public void markEmailAsVerified(TestUser user, Instant verifiedAt) {
    byId.computeIfPresent(user.authIdentifier(), (k, u) -> u.withEmailVerifiedAt(verifiedAt));
  }
}
