package io.belac.larajava.http;

import java.io.OutputStream;

/// Writes a streamed HTTP response body chunk by chunk (used by `Response.stream(...)`,
/// `Response.streamDownload(...)`, and `Response.streamEvents(...)`).
@FunctionalInterface
public interface StreamWriter {

  void write(OutputStream out) throws Exception;
}
