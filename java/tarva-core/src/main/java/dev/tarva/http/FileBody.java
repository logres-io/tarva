package dev.tarva.http;

import dev.tarva.ValueBased;
import java.nio.file.Path;

/// A response body backed by a file on disk, or the `size` bytes of it from `offset`, sent directly
/// by the HTTP server without loading it into the heap.
@ValueBased
public record FileBody(Path path, long offset, long size) implements ResponseBody {

  /// The first `size` bytes of the file, which is all of it when `size` is the file's own.
  public FileBody(Path path, long size) {
    this(path, 0, size);
  }

  @Override
  public int length() {
    return (int) Math.min(Integer.MAX_VALUE, size);
  }
}
