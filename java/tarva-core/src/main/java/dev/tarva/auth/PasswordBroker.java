package dev.tarva.auth;

import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.hash.Hasher;
import dev.tarva.hash.PasswordHash;
import dev.tarva.routing.Urls;
import dev.tarva.session.Session;
import dev.tarva.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HexFormat;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Creates, validates and consumes single-use password-reset tokens (60-minute lifetime, 60-second
/// per-email throttle, SHA-256 hashed at rest).
public final class PasswordBroker {

  public static final ServiceKey<PasswordBroker> KEY = ServiceKey.create("password_broker");

  private static final Duration DEFAULT_TTL = Duration.ofMinutes(60);
  private static final Duration DEFAULT_THROTTLE = Duration.ofSeconds(60);
  private static final HexFormat HEX = HexFormat.of();

  private final PasswordTokenStore store;
  private final Hasher hasher;
  private final InstantSource clock;
  private final Duration ttl;
  private final Duration throttle;

  private PasswordBroker(
      PasswordTokenStore store,
      Hasher hasher,
      InstantSource clock,
      Duration ttl,
      Duration throttle) {
    this.store = store;
    this.hasher = hasher;
    this.clock = clock;
    this.ttl = ttl;
    this.throttle = throttle;
  }

  public static PasswordBroker boot(BootContext ctx) {
    return new PasswordBroker(
        new MemoryPasswordTokenStore(),
        ctx.service(Hasher.KEY),
        ctx.clock(),
        DEFAULT_TTL,
        DEFAULT_THROTTLE);
  }

  public static PasswordBroker of(
      PasswordTokenStore store,
      Hasher hasher,
      InstantSource clock,
      Duration ttl,
      Duration throttle) {
    return new PasswordBroker(store, hasher, clock, ttl, throttle);
  }

  /// Creates a single-use reset link pointing to the `password.reset` route (`{token}` +
  /// `?email=...`). Returns `null` when no user exists for `email` or a link was already issued
  /// within the throttle window (60s), so callers never leak account existence.
  public <U extends Authenticatable> @Nullable String createResetUrl(
      UserProvider<U> provider, String email) {
    String normalized = email.strip().toLowerCase(Locale.ROOT);
    U user = provider.findByCredentials(normalized);
    if (user == null) {
      return null;
    }
    Instant now = clock.instant();
    PasswordTokenEntry existing = store.find(normalized);
    if (existing != null && existing.createdAt().plus(throttle).isAfter(now)) {
      return null;
    }
    String rawToken = Session.generateToken();
    store.put(normalized, new PasswordTokenEntry(sha256Hex(rawToken), now));
    return Urls.route("password.reset", "token", rawToken, "email", normalized);
  }

  /// Checks whether `token` is currently valid for `email` without consuming it. Returns the user
  /// or `null`.
  public <U extends Authenticatable> @Nullable U validateToken(
      UserProvider<U> provider, String email, String token) {
    String normalized = email.strip().toLowerCase(Locale.ROOT);
    return validEntry(normalized, token) == null ? null : provider.findByCredentials(normalized);
  }

  private @Nullable PasswordTokenEntry validEntry(String normalized, String token) {
    PasswordTokenEntry entry = store.find(normalized);
    if (entry == null) {
      return null;
    }
    if (entry.createdAt().plus(ttl).isBefore(clock.instant())) {
      store.delete(normalized);
      return null;
    }
    String expected = entry.tokenHash();
    String actual = sha256Hex(token);
    if (!MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.US_ASCII), actual.getBytes(StandardCharsets.US_ASCII))) {
      return null;
    }
    return entry;
  }

  /// Verifies and consumes `token`, hashes and stores `newPassword`, clears the user's remember
  /// token (invalidating all other devices), and returns the refreshed user. Throws
  /// [ValidationException] on `email` (`"This password reset token is invalid."`) when invalid or
  /// expired.
  public <U extends Authenticatable> U resetPassword(
      UserProvider<U> provider, String email, String token, String newPassword) {
    String normalized = email.strip().toLowerCase(Locale.ROOT);
    PasswordTokenEntry entry = validEntry(normalized, token);
    U user = entry == null ? null : provider.findByCredentials(normalized);
    // The token is used up before the password changes, and only one request can use it.
    if (user == null
        || !store.consume(normalized, entry)) {
      throw ValidationException.withMessages("email", "This password reset token is invalid.");
    }
    PasswordHash hashed = hasher.make(newPassword);
    provider.updatePassword(user, hashed.value());
    provider.updateRememberToken(user, null);
    U refreshed = provider.findById(user.authIdentifier());
    return refreshed != null ? refreshed : user;
  }

  private static String sha256Hex(String value) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8));
      return HEX.formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
