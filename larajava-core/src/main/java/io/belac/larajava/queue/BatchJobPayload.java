package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record BatchJobPayload(String batchId, String jobName, String payloadJson) {}
