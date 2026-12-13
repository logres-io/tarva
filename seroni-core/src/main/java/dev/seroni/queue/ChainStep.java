package dev.seroni.queue;

import dev.seroni.ValueBased;

@ValueBased
record ChainStep(String jobName, String payloadJson) {}
