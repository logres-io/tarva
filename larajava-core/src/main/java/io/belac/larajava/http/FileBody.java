package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.nio.file.Path;

/// A response body backed by a file on disk, sent directly by the HTTP server without loading it
/// into the heap.
@ValueBased
public record FileBody(Path path, long size) implements ResponseBody {

  @Override
  public int length() {
    return (int) Math.min(Integer.MAX_VALUE, size);
  }
}
