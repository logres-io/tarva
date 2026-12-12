package io.belac.larajava.database.queue;

import io.belac.larajava.ValueBased;
import io.belac.larajava.queue.AtDispatchJob;

@ValueBased
record DbQueueImmediateJob(String label) implements AtDispatchJob {}
