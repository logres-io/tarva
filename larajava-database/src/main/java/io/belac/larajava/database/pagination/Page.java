package io.belac.larajava.database.pagination;

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.Current;
import org.jspecify.annotations.Nullable;

/// Which page to read: its number (from 1), its size, and the query parameter that carries the
/// number in page links.
///
/// ```java
/// Page.fromRequest(15)             // ?page=2 → page 2 of 15 rows
/// Page.fromRequest("users", 15)    // ?users=2
/// Page.of(2, 15)                   // in a command or a test
/// ```
///
/// @param number the page number, from 1
/// @param size the rows per page, at least 1
/// @param parameter the query parameter holding the page number
@ValueBased
public record Page(int number, int size, String parameter) {

  /// The query parameter used unless another is given.
  public static final String PARAMETER = "page";

  /// Checks that the number and size are at least 1 and the parameter has a name.
  public Page {
    if (number < 1) {
      throw new IllegalArgumentException("a page number starts at 1, not " + number);
    }
    if (size < 1) {
      throw new IllegalArgumentException("a page holds at least 1 row, not " + size);
    }
    if (parameter.isEmpty()) {
      throw new IllegalArgumentException("the page parameter needs a name");
    }
  }

  /// Page `number` of `size` rows, with the parameter `page`.
  public static Page of(int number, int size) {
    return new Page(number, size, PARAMETER);
  }

  /// The page the current request asks for with `?page=`; a missing, non-numeric or below-1
  /// value reads as page 1. Throws [IllegalStateException] outside a request.
  public static Page fromRequest(int size) {
    return fromRequest(PARAMETER, size);
  }

  /// [#fromRequest(int)] with another parameter, for two paginated lists on one page.
  public static Page fromRequest(String parameter, int size) {
    return new Page(number(Current.request().query(parameter)), size, parameter);
  }

  /// The rows before this page: `(number - 1) * size`.
  public long offset() {
    return (long) (number - 1) * size;
  }

  /// A page number from a query parameter; 1 for anything that is not a whole number from 1.
  static int number(@Nullable String value) {
    if (value == null) {
      return 1;
    }
    try {
      int n = Integer.parseInt(value.strip());
      return Math.max(n, 1);
    } catch (NumberFormatException e) {
      return 1;
    }
  }
}
