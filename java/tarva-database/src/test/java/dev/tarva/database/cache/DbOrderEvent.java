package dev.tarva.database.cache;

import dev.tarva.ValueBased;

@ValueBased
record DbOrderEvent(long orderId) {}
