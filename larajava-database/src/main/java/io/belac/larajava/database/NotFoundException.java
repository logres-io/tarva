package io.belac.larajava.database;

import io.belac.larajava.http.HttpException;

/// A query that must find a row found none. A handler that lets it through answers 404.
public final class NotFoundException extends HttpException {

  private static final long serialVersionUID = 1L;

  public NotFoundException() {
    super(404, "Not Found");
  }
}
