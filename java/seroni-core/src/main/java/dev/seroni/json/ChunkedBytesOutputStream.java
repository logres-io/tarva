package dev.seroni.json;

import dev.seroni.http.ByteChunksBody;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Segmented output stream for Jackson JSON writing that never reallocates or copies earlier
/// chunks, emitting a [ByteChunksBody] directly for zero-copy Netty writes.
final class ChunkedBytesOutputStream extends OutputStream {

  private static final int INITIAL_CHUNK = 512;
  private static final int MAX_CHUNK = 4096;

  private byte[] current = new byte[INITIAL_CHUNK];
  private int pos;
  private int total;
  private @Nullable List<byte[]> completed;

  @Override
  public void write(int b) {
    if (pos == current.length) {
      grow();
    }
    current[pos++] = (byte) b;
    total++;
  }

  @Override
  public void write(byte[] b, int off, int len) {
    int remaining = len;
    int src = off;
    while (remaining > 0) {
      int space = current.length - pos;
      if (space == 0) {
        grow();
        space = current.length;
      }
      int copy = Math.min(space, remaining);
      System.arraycopy(b, src, current, pos, copy);
      pos += copy;
      src += copy;
      remaining -= copy;
      total += copy;
    }
  }

  ByteChunksBody toBody() {
    if (completed == null) {
      return new ByteChunksBody(new byte[][] {current}, pos, total);
    }
    int count = completed.size();
    byte[][] chunks = new byte[count + 1][];
    for (int i = 0; i < count; i++) {
      chunks[i] = completed.get(i);
    }
    chunks[count] = current;
    return new ByteChunksBody(chunks, pos, total);
  }

  private void grow() {
    if (completed == null) {
      completed = new ArrayList<>(4);
    }
    completed.add(current);
    int nextSize = Math.min(current.length << 1, MAX_CHUNK);
    current = new byte[nextSize];
    pos = 0;
  }
}
