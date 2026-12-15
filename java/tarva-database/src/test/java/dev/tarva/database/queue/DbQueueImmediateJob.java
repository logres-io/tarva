package dev.tarva.database.queue;

import dev.tarva.ValueBased;
import dev.tarva.queue.AtDispatchJob;

@ValueBased
record DbQueueImmediateJob(String label) implements AtDispatchJob {}
