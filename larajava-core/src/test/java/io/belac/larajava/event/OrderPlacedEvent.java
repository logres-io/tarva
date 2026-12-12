package io.belac.larajava.event;

import io.belac.larajava.ValueBased;

@ValueBased
record OrderPlacedEvent(long orderId, int totalCents) implements TestAuditable {

  @Override
  public String auditLabel() {
    return "order:" + orderId;
  }
}
