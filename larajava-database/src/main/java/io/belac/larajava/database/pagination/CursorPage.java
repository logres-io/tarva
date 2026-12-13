package io.belac.larajava.database.pagination;

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.Current;
import org.jspecify.annotations.Nullable;

/// Input to `cursorPaginate`: an optional [Cursor], page size, and query parameter name.
@ValueBased
public record CursorPage(@Nullable Cursor cursor, int size, String parameter) {

  public static final String DEFAULT_PARAMETER = "cursor";

  public CursorPage {
    if (size < 1) {
      throw new IllegalArgumentException("page size must be at least 1, not " + size);
    }
    if (parameter.isEmpty()) {
      throw new IllegalArgumentException("cursor parameter name must not be empty");
    }
  }

  /// Reads the `cursor` query parameter from the current request (or starts at the first page
  /// outside a request).
  public static CursorPage fromRequest(int size) {
    return fromRequest(DEFAULT_PARAMETER, size);
  }

  /// Reads a custom cursor query parameter from the current request.
  public static CursorPage fromRequest(String parameter, int size) {
    String raw = Current.inRequest() ? Current.request().query(parameter) : null;
    return new CursorPage(Cursor.decode(raw), size, parameter);
  }

  /// A cursor page from an encoded cursor string (null or malformed starts at the first page).
  public static CursorPage of(@Nullable String encodedCursor, int size) {
    return new CursorPage(Cursor.decode(encodedCursor), size, DEFAULT_PARAMETER);
  }

  /// A cursor page from a decoded [Cursor] (null starts at the first page).
  public static CursorPage of(@Nullable Cursor cursor, int size) {
    return new CursorPage(cursor, size, DEFAULT_PARAMETER);
  }
}
