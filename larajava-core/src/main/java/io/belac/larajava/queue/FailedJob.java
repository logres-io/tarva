package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;

/// A permanently failed job recorded by a [QueueDriver].
@ValueBased
public record FailedJob(
    String uuid,
    String connection,
    String queue,
    String name,
    String payloadJson,
    String exception,
    Instant failedAt) {

  /// Formats `error` with its stack trace for durable failed-job storage.
  public static String formatException(Throwable error) {
    StringWriter sw = new StringWriter(512);
    error.printStackTrace(new PrintWriter(sw));
    return sw.toString();
  }
}
