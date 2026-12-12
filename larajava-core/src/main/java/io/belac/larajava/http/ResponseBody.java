package io.belac.larajava.http;

/// What a response carries. Streaming bodies arrive with the streaming work in a later phase.
public sealed interface ResponseBody permits EmptyBody, BytesBody, ViewBody {

  /// The length in bytes.
  int length();
}
