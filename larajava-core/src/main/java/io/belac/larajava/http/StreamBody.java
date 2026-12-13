package io.belac.larajava.http;

/// A streamed response body produced on demand via a [StreamWriter] (chunked HTTP transfer or
/// Server-Sent Events).
public final class StreamBody implements ResponseBody {

  private final StreamWriter writer;

  public StreamBody(StreamWriter writer) {
    this.writer = writer;
  }

  public StreamWriter writer() {
    return writer;
  }

  /// Streaming bodies have unknown length upfront (`-1`).
  @Override
  public int length() {
    return -1;
  }
}
