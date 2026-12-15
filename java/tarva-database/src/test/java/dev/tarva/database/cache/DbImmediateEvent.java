package dev.tarva.database.cache;

import dev.tarva.ValueBased;
import dev.tarva.event.AtDispatchEvent;

@ValueBased
record DbImmediateEvent(long orderId) implements AtDispatchEvent {}
