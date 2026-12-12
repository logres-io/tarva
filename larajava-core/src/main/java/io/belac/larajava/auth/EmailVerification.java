package io.belac.larajava.auth;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Request;
import io.belac.larajava.routing.Urls;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;

/// Signed email-verification link generation and verification, matching Laravel Go & Rust.
public final class EmailVerification {

  private static final Duration DEFAULT_LIFETIME = Duration.ofMinutes(60);
  private static final HexFormat HEX = HexFormat.of();

  private EmailVerification() {}

  /// Generates a temporary signed URL (valid 60 minutes) pointing to the `verification.verify`
  /// route with `{id}` and `{hash}` parameters.
  public static String verificationUrl(MustVerifyEmail user) {
    return verificationUrl(user, DEFAULT_LIFETIME);
  }

  /// Generates a temporary signed URL valid for `lifetime`.
  public static String verificationUrl(MustVerifyEmail user, Duration lifetime) {
    return Urls.temporarySignedRoute(
        "verification.verify",
        lifetime,
        "id", user.authIdentifier(),
        "hash", emailHash(user.emailForVerification()));
  }

  /// Verifies the signed link against the currently logged-in user and marks their email as
  /// verified (idempotent if already verified). Throws `403` when the signature, ID, or email hash
  /// is invalid or expired.
  public static <U extends MustVerifyEmail> U verify(
      Request request, UserProvider<U> provider, Class<U> userType) {
    if (!Urls.hasValidSignature(request)) {
      throw new HttpException(403, "Invalid verification link.");
    }
    U user = Auth.requireUser(userType);
    String id = request.param("id");
    String hash = request.param("hash");
    if (!user.authIdentifier().equals(id)) {
      throw new HttpException(403, "Invalid verification link.");
    }
    String expectedHash = emailHash(user.emailForVerification());
    if (!MessageDigest.isEqual(
        expectedHash.getBytes(StandardCharsets.US_ASCII),
        hash.getBytes(StandardCharsets.US_ASCII))) {
      throw new HttpException(403, "Invalid verification link.");
    }
    if (!user.hasVerifiedEmail()) {
      provider.markEmailAsVerified(user, Current.app().clock().instant());
      U refreshed = provider.findById(user.authIdentifier());
      if (refreshed != null) {
        if (AuthContext.CURRENT.isBound()) {
          AuthContext.CURRENT.get().setUser(refreshed);
        }
        return refreshed;
      }
    }
    return user;
  }

  static String emailHash(String email) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-1")
          .digest(email.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
      return HEX.formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
