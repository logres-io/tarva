package io.belac.larajava.http;

/// What a response carries: empty, in-memory bytes, rendered view, file on disk, or stream.
public sealed interface ResponseBody permits EmptyBody, BytesBody, ViewBody, FileBody, StreamBody {

  /// The length in bytes, or `-1` for a streamed response of unknown length.
  int length();
}
