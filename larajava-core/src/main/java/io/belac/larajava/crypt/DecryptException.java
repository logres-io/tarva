package io.belac.larajava.crypt;

/// Raised when a ciphertext is malformed, tampered with, or encrypted under an unknown key.
public final class DecryptException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public DecryptException(String message) {
    super(message);
  }

  public DecryptException(String message, Throwable cause) {
    super(message, cause);
  }
}
