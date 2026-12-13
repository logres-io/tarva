package dev.seroni.database.queue;

import dev.seroni.ValueBased;
import dev.seroni.queue.AtDispatchJob;

@ValueBased
record DbQueueImmediateJob(String label) implements AtDispatchJob {}
