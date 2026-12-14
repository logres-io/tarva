package dev.seroni.database.cache;

import dev.seroni.ValueBased;
import dev.seroni.event.AtDispatchEvent;

@ValueBased
record DbImmediateEvent(long orderId) implements AtDispatchEvent {}
