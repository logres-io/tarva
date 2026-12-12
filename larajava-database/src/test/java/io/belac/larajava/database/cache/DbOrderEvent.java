package io.belac.larajava.database.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record DbOrderEvent(long orderId) {}
