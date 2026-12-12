package io.belac.larajava.database.cache;

import io.belac.larajava.ValueBased;
import io.belac.larajava.event.AtDispatchEvent;

@ValueBased
record DbImmediateEvent(long orderId) implements AtDispatchEvent {}
