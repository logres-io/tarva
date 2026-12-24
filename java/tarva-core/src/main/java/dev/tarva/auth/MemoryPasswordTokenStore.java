package dev.tarva.auth;

import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// In-memory [PasswordTokenStore], suitable for single-node apps and tests.
public final class MemoryPasswordTokenStore implements PasswordTokenStore {

  private final ConcurrentHashMap<String, PasswordTokenEntry> entries = new ConcurrentHashMap<>();

  @Override
  public void put(String email, PasswordTokenEntry entry) {
    entries.put(email, entry);
  }

  @Override
  public @Nullable PasswordTokenEntry find(String email) {
    return entries.get(email);
  }

  @Override
  public void delete(String email) {
    entries.remove(email);
  }

  @Override
  public boolean consume(String email, PasswordTokenEntry entry) {
    return entries.remove(email, entry);
  }
}
