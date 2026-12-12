package io.belac.larajava.inertia;

/// A page could not be rendered: its route has no Inertia middleware, a prop would replace the
/// page's head, or a prop failed with a checked exception.
public final class InertiaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public InertiaException(String message) {
    super(message);
  }

  public InertiaException(String message, Throwable cause) {
    super(message, cause);
  }
}
