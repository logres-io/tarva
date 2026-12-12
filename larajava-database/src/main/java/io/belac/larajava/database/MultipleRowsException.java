package io.belac.larajava.database;

/// A query that must find exactly one row found several.
public final class MultipleRowsException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public MultipleRowsException() {
    super("more than one row matched where exactly one was expected");
  }
}
