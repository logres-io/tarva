package io.belac.larajava.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.broadcast.Broadcast;
import io.belac.larajava.broadcast.Channel;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.json.Json;
import io.belac.larajava.server.HttpServer;
import io.belac.larajava.server.ServerConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

final class ReverbWebSocketTest {

  @Test
  void reverbProtocolPublicPrivatePresenceAndWhispersOverLiveVertx() throws Exception {
    try (Application app = Application.configure(Env.of(Map.of(
            "HTTP_HOST", "127.0.0.1",
            "HTTP_PORT", "0",
            "REVERB_APP_KEY", "test-key",
            "REVERB_APP_SECRET", "test-secret")))
        .withServer(VertxHttpServer.factory())
        .build();
        HttpServer server = app.serve(ServerConfig.from(app.config()));
        HttpClient client = HttpClient.newHttpClient()) {

      URI wsUri = URI.create("ws://127.0.0.1:" + server.port() + "/app/test-key");
      TestWsListener l1 = new TestWsListener();
      TestWsListener l2 = new TestWsListener();
      WebSocket ws1 = client.newWebSocketBuilder().buildAsync(wsUri, l1).join();
      WebSocket ws2 = client.newWebSocketBuilder().buildAsync(wsUri, l2).join();

      // 1. Connection established + socket_id
      JsonNode est1 = Json.mapper().readTree(l1.nextMessage());
      assertThat(est1.get("event").stringValue()).isEqualTo("pusher:connection_established");
      String sid1 = Json.mapper().readTree(est1.get("data").stringValue()).get("socket_id").stringValue();

      JsonNode est2 = Json.mapper().readTree(l2.nextMessage());
      String sid2 = Json.mapper().readTree(est2.get("data").stringValue()).get("socket_id").stringValue();

      // 2. Ping -> Pong
      ws1.sendText(Json.string(Map.of("event", "pusher:ping", "data", Map.of())), true).join();
      assertThat(Json.mapper().readTree(l1.nextMessage()).get("event").stringValue()).isEqualTo("pusher:pong");

      // 3. Public channel subscribe + Broadcast.send delivery
      ws1.sendText(Json.string(Map.of("event", "pusher:subscribe", "data", Map.of("channel", "news"))), true).join();
      assertThat(Json.mapper().readTree(l1.nextMessage()).get("event").stringValue())
          .isEqualTo("pusher_internal:subscription_succeeded");

      app.run(() -> Broadcast.send(List.of(Channel.of("news")), "headline", Map.of("title", "Hello")));
      JsonNode broadcastFrame = Json.mapper().readTree(l1.nextMessage());
      assertThat(broadcastFrame.get("event").stringValue()).isEqualTo("headline");
      assertThat(broadcastFrame.get("channel").stringValue()).isEqualTo("news");
      assertThat(broadcastFrame.get("data").stringValue()).contains("\"title\":\"Hello\"");

      // 4. Presence channel subscribe for ws1 & ws2 + member_added + whisper
      String chData1 = Json.string(Map.of("user_id", "1", "user_info", Map.of("name", "Ada")));
      String auth1 = app.call(() -> Broadcast.manager().signAuth(sid1, "presence-chat", chData1));
      ws1.sendText(Json.string(Map.of(
          "event", "pusher:subscribe",
          "data", Map.of("channel", "presence-chat", "auth", auth1, "channel_data", chData1))), true).join();
      JsonNode sub1 = Json.mapper().readTree(l1.nextMessage());
      assertThat(sub1.get("event").stringValue()).isEqualTo("pusher_internal:subscription_succeeded");
      assertThat(sub1.get("data").stringValue()).contains("\"count\":1");

      String chData2 = Json.string(Map.of("user_id", "2", "user_info", Map.of("name", "Alan")));
      String auth2 = app.call(() -> Broadcast.manager().signAuth(sid2, "presence-chat", chData2));
      ws2.sendText(Json.string(Map.of(
          "event", "pusher:subscribe",
          "data", Map.of("channel", "presence-chat", "auth", auth2, "channel_data", chData2))), true).join();
      JsonNode sub2 = Json.mapper().readTree(l2.nextMessage());
      assertThat(sub2.get("data").stringValue()).contains("\"count\":2");
      JsonNode added = Json.mapper().readTree(l1.nextMessage());
      assertThat(added.get("event").stringValue()).isEqualTo("pusher_internal:member_added");
      assertThat(added.get("data").stringValue()).contains("\"name\":\"Alan\"");

      // Client whisper from ws1 reaches ws2
      ws1.sendText(Json.string(Map.of(
          "event", "client-typing",
          "channel", "presence-chat",
          "data", Map.of("user", "Ada"))), true).join();
      JsonNode whisper = Json.mapper().readTree(l2.nextMessage());
      assertThat(whisper.get("event").stringValue()).isEqualTo("client-typing");

      ws1.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
      ws2.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
    }
  }
}
