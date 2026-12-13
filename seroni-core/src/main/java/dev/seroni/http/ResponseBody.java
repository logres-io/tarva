package dev.seroni.http;

/// What a response carries: empty, in-memory bytes, segmented byte chunks, rendered view, file
/// on disk, or stream.
public sealed interface ResponseBody
    permits EmptyBody, BytesBody, ByteChunksBody, ViewBody, FileBody, StreamBody {

  /// The length in bytes, or `-1` for a streamed response of unknown length.
  int length();
}
