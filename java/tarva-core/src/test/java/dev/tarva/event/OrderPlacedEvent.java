package dev.tarva.event;

import dev.tarva.ValueBased;

@ValueBased
record OrderPlacedEvent(long orderId, int totalCents) implements TestAuditable {

  @Override
  public String auditLabel() {
    return "order:" + orderId;
  }
}
