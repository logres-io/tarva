package dev.tarva.queue;

import dev.tarva.ValueBased;

/// One attempt of a claimed job. `registration` runs it; `policy` gives its tries and backoff, which
/// differ for a chain or a batch: see [QueueManager#policyOf(JobRegistration, Object)].
@ValueBased
record JobRun(
    QueueDriver driver,
    JobRegistration<?> registration,
    JobRegistration<?> policy,
    QueuedJob job,
    JobEnvelope envelope,
    Object payload,
    JobContext context) {

  /// The job to keep in the list of failed jobs. The batch has counted this failure, so a retry runs
  /// the job inside it on its own.
  QueuedJob asFailed() {
    if (!(payload instanceof BatchJobPayload batch)) {
      return job;
    }
    return new QueuedJob(
        job.id(),
        job.queue(),
        batch.jobName(),
        envelope.encodeWith(batch.payloadJson()),
        job.attempts(),
        job.exceptions(),
        job.createdAt(),
        job.availableAt(),
        job.retryUntil());
  }
}
