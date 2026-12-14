package dev.seroni.event;

import dev.seroni.ValueBased;

@ValueBased
record StockReservedEvent(long orderId) implements AtDispatchEvent {}
