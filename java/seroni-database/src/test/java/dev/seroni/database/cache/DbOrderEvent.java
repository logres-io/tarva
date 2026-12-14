package dev.seroni.database.cache;

import dev.seroni.ValueBased;

@ValueBased
record DbOrderEvent(long orderId) {}
