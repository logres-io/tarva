package io.belac.larajava.auth;

/// Implemented by user types whose email address must be verified before accessing routes
/// protected by [RequireVerifiedEmail].
public interface MustVerifyEmail extends Authenticatable {

  /// Whether the user has verified their email address.
  boolean hasVerifiedEmail();

  /// The email address that verification links are signed for.
  String emailForVerification();
}
