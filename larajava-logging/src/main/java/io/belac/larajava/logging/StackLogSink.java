package io.belac.larajava.logging;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/// Fans each formatted log line out to multiple underlying [LogSink]s (`LOG_CHANNEL=stack`).
final class StackLogSink implements LogSink {

  private final List<LogSink> sinks;

  StackLogSink(List<LogSink> sinks) {
    this.sinks = List.copyOf(sinks);
  }

  @Override
  public void write(byte[] line, Instant now) throws IOException {
    for (LogSink sink : sinks) {
      try {
        sink.write(line, now);
      } catch (IOException ignored) {
      }
    }
  }
}
