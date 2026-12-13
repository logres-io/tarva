package dev.seroni.auth;

import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.session.Session;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Session-backed Two-Factor Authentication (2FA) challenge helper pairing with [Totp] and
/// [RequireTwoFactor] middleware.
public final class TwoFactor {

  public static final String SESSION_VERIFIED_AT = "_two_factor_verified_at";

  private TwoFactor() {}

  /// Marks the active session as having passed two-factor verification.
  public static void markVerified(Session session, InstantSource clock) {
    session.put(SESSION_VERIFIED_AT, Long.toString(clock.instant().getEpochSecond()));
  }

  /// Clears two-factor verification state from the session (e.g. on logout or re-enrollment).
  public static void forget(Session session) {
    session.forget(SESSION_VERIFIED_AT);
  }

  /// Whether this session has completed two-factor verification.
  public static boolean isVerified(Session session) {
    String val = session.string(SESSION_VERIFIED_AT);
    return val != null && !val.isBlank();
  }

  /// Verifies a 6-digit TOTP `code` against `base32Secret` and marks the session verified on
  /// success.
  public static boolean verifyChallenge(
      Session session, String base32Secret, String code, InstantSource clock) {
    if (!Totp.verify(base32Secret, code.strip(), clock)) {
      return false;
    }
    markVerified(session, clock);
    return true;
  }

  /// Hashes a list of plaintext recovery codes (`Totp.generateRecoveryCodes(...)`) with SHA-256
  /// for safe database persistence.
  public static List<String> hashRecoveryCodes(List<String> plainCodes) {
    List<String> out = new ArrayList<>(plainCodes.size());
    for (String c : plainCodes) {
      out.add(ApplicationIdentityService.sha256Hex(normalizeRecovery(c)));
    }
    return List.copyOf(out);
  }

  /// Verifies a single-use recovery code against `hashedCodes`. When valid, marks `session`
  /// verified and returns the updated list of remaining hashes (excluding the consumed code);
  /// returns `null` when invalid.
  public static @Nullable List<String> consumeRecoveryCode(
      Session session, String candidateCode, List<String> hashedCodes, InstantSource clock) {
    String candidateHash = ApplicationIdentityService.sha256Hex(normalizeRecovery(candidateCode));
    int matchedIndex = -1;
    for (int i = 0; i < hashedCodes.size(); i++) {
      if (ApplicationIdentityService.constantTimeEquals(hashedCodes.get(i), candidateHash)) {
        matchedIndex = i;
      }
    }
    if (matchedIndex < 0) {
      return null;
    }
    List<String> remaining = new ArrayList<>(hashedCodes.size() - 1);
    for (int i = 0; i < hashedCodes.size(); i++) {
      if (i != matchedIndex) {
        remaining.add(hashedCodes.get(i));
      }
    }
    markVerified(session, clock);
    return List.copyOf(remaining);
  }

  private static String normalizeRecovery(String code) {
    return code.strip().toUpperCase(Locale.ROOT);
  }
}
