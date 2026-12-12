package io.belac.larajava.event;

import io.belac.larajava.ValueBased;

@ValueBased
record StockReservedEvent(long orderId) implements AtDispatchEvent {}
