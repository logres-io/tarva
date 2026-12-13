package io.belac.larajava.logging;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;

/// Writes formatted log bytes to an [OutputStream] (`stderr`, `stdout`, or custom test stream).
final class StreamLogSink implements LogSink {

  private final OutputStream out;

  StreamLogSink(OutputStream out) {
    this.out = out;
  }

  @Override
  public void write(byte[] line, Instant now) throws IOException {
    out.write(line);
    out.flush();
  }
}
