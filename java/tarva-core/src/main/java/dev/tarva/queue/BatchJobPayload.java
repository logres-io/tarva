package dev.tarva.queue;

import dev.tarva.ValueBased;

@ValueBased
record BatchJobPayload(String batchId, String jobName, String payloadJson) {}
