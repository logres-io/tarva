package dev.seroni.http;

import dev.seroni.ValueBased;

/// A response body stored across one or more non-copied byte chunks, used so JSON serialization
/// writes directly into output slices without a final array copy.
///
/// Every chunk except the last is full (`chunk.length` bytes); the last chunk holds `lastLength`
/// valid bytes. Never mutate any chunk array after constructing this body.
@ValueBased
public record ByteChunksBody(byte[][] chunks, int lastLength, int length) implements ResponseBody {

  /// Concatenates the chunks into a single byte array (primarily for tests and in-memory
  /// inspection; the HTTP server wraps each chunk directly without copying).
  public byte[] toByteArray() {
    if (length == 0) {
      return new byte[0];
    }
    if (chunks.length == 1 && lastLength == chunks[0].length) {
      return chunks[0];
    }
    byte[] out = new byte[length];
    int offset = 0;
    int lastIdx = chunks.length - 1;
    for (int i = 0; i < lastIdx; i++) {
      byte[] chunk = chunks[i];
      System.arraycopy(chunk, 0, out, offset, chunk.length);
      offset += chunk.length;
    }
    System.arraycopy(chunks[lastIdx], 0, out, offset, lastLength);
    return out;
  }
}
