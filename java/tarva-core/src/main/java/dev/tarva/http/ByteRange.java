package dev.tarva.http;

import dev.tarva.ValueBased;

/// A single resolved inclusive HTTP byte range (`start`..`end` within `totalLength`).
@ValueBased
public record ByteRange(long start, long end, long totalLength) {

  public long length() {
    return end - start + 1;
  }

  public String contentRangeHeader() {
    return "bytes " + start + "-" + end + "/" + totalLength;
  }
}
