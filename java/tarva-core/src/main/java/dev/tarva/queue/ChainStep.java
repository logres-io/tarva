package dev.tarva.queue;

import dev.tarva.ValueBased;

@ValueBased
record ChainStep(String jobName, String payloadJson) {}
