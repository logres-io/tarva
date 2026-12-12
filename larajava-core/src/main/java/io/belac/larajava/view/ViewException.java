package io.belac.larajava.view;

/// Thrown when a view cannot be found or fails to render.
public final class ViewException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ViewException(String message) {
    super(message);
  }

  public ViewException(String message, Throwable cause) {
    super(message, cause);
  }
}
