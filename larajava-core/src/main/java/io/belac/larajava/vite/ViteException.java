package io.belac.larajava.vite;

/// The Vite manifest is missing, is not a manifest, or does not hold what was asked for.
public final class ViteException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final boolean noBuild;

  public ViteException(String message) {
    super(message);
    this.noBuild = false;
  }

  public ViteException(String message, Throwable cause) {
    this(message, cause, false);
  }

  ViteException(String message, Throwable cause, boolean noBuild) {
    super(message, cause);
    this.noBuild = noBuild;
  }

  /// Whether the failure is that there is no build to read: nobody has run `npm run build`,
  /// and the development server is not running. Views render without assets then.
  public boolean noBuild() {
    return noBuild;
  }
}
