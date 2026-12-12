package io.belac.larajava.http;

import java.util.Arrays;

/// Collects headers for a [Headers]. Used once, by one thread.
public final class HeadersBuilder {

  private String[] pairs;
  private int size;

  HeadersBuilder(int expected) {
    this.pairs = new String[Math.max(2, expected * 2)];
  }

  public HeadersBuilder add(String name, String value) {
    if (size == pairs.length) {
      pairs = Arrays.copyOf(pairs, pairs.length * 2);
    }
    pairs[size++] = name;
    pairs[size++] = value;
    return this;
  }

  public Headers build() {
    return size == 0 ? Headers.empty() : new Headers(Arrays.copyOf(pairs, size));
  }
}
