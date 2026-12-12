package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import org.jspecify.annotations.Nullable;

/// Request headers, immutable and case-insensitive.
///
/// Stored as one flat array of names and values, with names kept as the client sent them, so a
/// request with a dozen headers costs one array instead of a map of lists and no copied
/// strings. Lookups are linear and ignore case, which beats hashing at the sizes real requests
/// have.
@ValueBased
public final class Headers implements Iterable<Header> {

  private static final Headers EMPTY = new Headers(new String[0]);

  private final String[] pairs;

  Headers(String[] pairs) {
    this.pairs = pairs;
  }

  public static Headers empty() {
    return EMPTY;
  }

  /// Headers from alternating names and values: `of("Accept", "application/json")`.
  public static Headers of(String... namesAndValues) {
    if (namesAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("names and values must come in pairs");
    }
    HeadersBuilder b = new HeadersBuilder(namesAndValues.length / 2);
    for (int i = 0; i < namesAndValues.length; i += 2) {
      b.add(namesAndValues[i], namesAndValues[i + 1]);
    }
    return b.build();
  }

  public static HeadersBuilder builder(int expected) {
    return new HeadersBuilder(expected);
  }

  /// The first value for a name, or null.
  public @Nullable String first(String name) {
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i].equalsIgnoreCase(name)) {
        return pairs[i + 1];
      }
    }
    return null;
  }

  /// Every value for a name, in order.
  public List<String> all(String name) {
    List<String> out = new ArrayList<>(1);
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i].equalsIgnoreCase(name)) {
        out.add(pairs[i + 1]);
      }
    }
    return out;
  }

  public boolean has(String name) {
    return first(name) != null;
  }

  public int size() {
    return pairs.length / 2;
  }

  @Override
  public Iterator<Header> iterator() {
    return new Iterator<>() {
      private int i;

      @Override
      public boolean hasNext() {
        return i < pairs.length;
      }

      @Override
      public Header next() {
        if (i >= pairs.length) {
          throw new NoSuchElementException();
        }
        Header h = new Header(pairs[i], pairs[i + 1]);
        i += 2;
        return h;
      }
    };
  }
}
