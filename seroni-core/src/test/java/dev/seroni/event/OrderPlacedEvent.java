package dev.seroni.event;

import dev.seroni.ValueBased;

@ValueBased
record OrderPlacedEvent(long orderId, int totalCents) implements TestAuditable {

  @Override
  public String auditLabel() {
    return "order:" + orderId;
  }
}
