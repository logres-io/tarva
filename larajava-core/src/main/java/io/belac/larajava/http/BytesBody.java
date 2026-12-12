package io.belac.larajava.http;

import io.belac.larajava.ValueBased;

/// A body held in memory. The array is shared, not copied: never change it after handing it over.
@ValueBased
public record BytesBody(byte[] content) implements ResponseBody {

  @Override
  public int length() {
    return content.length;
  }
}
