package dev.tarva.database.queue;

import dev.tarva.ValueBased;

@ValueBased
record DbQueueOrderJob(long orderId, int amountCents) {}
