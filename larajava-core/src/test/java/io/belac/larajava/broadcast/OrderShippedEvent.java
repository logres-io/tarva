package io.belac.larajava.broadcast;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class OrderShippedEvent implements ShouldBroadcast {

  private final long orderId;

  OrderShippedEvent(long orderId) {
    this.orderId = orderId;
  }

  @Override
  public List<Channel> broadcastOn() {
    return List.of(Channel.privateChannel("orders." + orderId));
  }

  @Override
  public String broadcastAs() {
    return "order.shipped";
  }

  @Override
  public Map<String, @Nullable Object> broadcastWith() {
    return Map.of("order_id", orderId);
  }
}
