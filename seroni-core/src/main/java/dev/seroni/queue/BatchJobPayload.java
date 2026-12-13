package dev.seroni.queue;

import dev.seroni.ValueBased;

@ValueBased
record BatchJobPayload(String batchId, String jobName, String payloadJson) {}
