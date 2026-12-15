package dev.tarva.event;

import dev.tarva.ValueBased;

@ValueBased
record StockReservedEvent(long orderId) implements AtDispatchEvent {}
