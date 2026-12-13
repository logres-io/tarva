package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record ChainStep(String jobName, String payloadJson) {}
