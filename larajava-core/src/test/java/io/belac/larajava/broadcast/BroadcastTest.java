package io.belac.larajava.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class BroadcastTest {

  @Test
  void channelAuthPrivatePresenceAndBroadcastFake() throws Exception {
    try (Application app = Application.configure(Env.of(Map.of(
            "REVERB_APP_KEY", "my-key",
            "REVERB_APP_SECRET", "my-secret")))
        .withRouting(router -> router.post("/broadcasting/auth", Broadcast.authHandler()))
        .build()) {
      app.run(() -> {
        Broadcast.channel("orders.{orderId}", (req, params) -> "42".equals(params.get("orderId")));
        Broadcast.channel("room.{room}", (req, params) ->
            PresenceMember.of("u7", Map.of("name", "Ada", "room", params.get("room"))));
      });

      TestClient client = TestClient.of(app);

      // Private channel authorized
      TestResponse ok = client.postJson("/broadcasting/auth", Map.of(
          "socket_id", "123.456",
          "channel_name", "private-orders.42"));
      ok.assertOk();
      String auth = ok.json().get("auth").stringValue();
      assertThat(auth).startsWith("my-key:");
      assertThat(app.call(() -> Broadcast.manager().verifyAuth("123.456", "private-orders.42", null, auth)))
          .isTrue();

      // Private channel denied
      TestResponse denied = client.postJson("/broadcasting/auth", Map.of(
          "socket_id", "123.456",
          "channel_name", "private-orders.99"));
      assertThat(denied.status()).isEqualTo(403);

      // Presence channel authorized
      TestResponse pres = client.postJson("/broadcasting/auth", Map.of(
          "socket_id", "123.456",
          "channel_name", "presence-room.lobby"));
      pres.assertOk();
      String presAuth = pres.json().get("auth").stringValue();
      String channelData = pres.json().get("channel_data").stringValue();
      assertThat(channelData).contains("\"user_id\":\"u7\"").contains("\"name\":\"Ada\"");
      assertThat(app.call(() -> Broadcast.manager()
          .verifyAuth("123.456", "presence-room.lobby", channelData, presAuth)))
          .isTrue();

      // BroadcastFake records dispatched events
      try (BroadcastFake fake = BroadcastFake.on(app)) {
        app.run(() -> Broadcast.send(new OrderShippedEvent(42)));
        fake.assertBroadcastOn("private-orders.42", "order.shipped");
        fake.assertNotBroadcast("other.event");
      }
    }
  }
}
