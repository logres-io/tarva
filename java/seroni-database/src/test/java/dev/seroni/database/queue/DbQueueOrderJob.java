package dev.seroni.database.queue;

import dev.seroni.ValueBased;

@ValueBased
record DbQueueOrderJob(long orderId, int amountCents) {}
