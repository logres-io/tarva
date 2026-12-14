package dev.seroni.redis;

import dev.seroni.ValueBased;
import dev.seroni.queue.FailedJob;
import java.time.Instant;

/// Internal JSON envelope stored in Redis for a permanently failed job.
@ValueBased
record RedisFailedEnvelope(
    String uuid,
    String connection,
    String queue,
    String name,
    String payloadJson,
    String exception,
    long failedAtMs) {

  FailedJob toFailedJob() {
    return new FailedJob(
        uuid,
        connection,
        queue,
        name,
        payloadJson,
        exception,
        Instant.ofEpochMilli(failedAtMs));
  }
}
