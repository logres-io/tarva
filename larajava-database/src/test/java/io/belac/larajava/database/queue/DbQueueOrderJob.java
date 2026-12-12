package io.belac.larajava.database.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record DbQueueOrderJob(long orderId, int amountCents) {}
