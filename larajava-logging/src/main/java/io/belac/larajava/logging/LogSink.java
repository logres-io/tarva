package io.belac.larajava.logging;

import java.io.IOException;
import java.time.Instant;

/// Destination for formatted log lines (stream, single file, daily rotating file, or stack).
interface LogSink {

  void write(byte[] line, Instant now) throws IOException;
}
