package io.belac.larajava.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.Session;
import io.belac.larajava.session.SessionIdentity;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.session.StartSession;
import io.belac.larajava.testing.TestClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RedisSessionStoreTest {

  @Test
  void redisSessionStoreReadWriteDestroyExistingAndDestroyOthers(@TempDir Path dir)
      throws Exception {
    try (EphemeralRedis redis = EphemeralRedis.start(dir);
        RedisClient client = RedisClient.connect(RedisConfig.fromUrl(redis.url()))) {
      RedisSessionStore store = new RedisSessionStore(client, "testapp");
      Duration ttl = Duration.ofMinutes(30);
      SessionIdentity user42 = new SessionIdentity("42", "127.0.0.1", "TestAgent");

      // New session write + read
      store.write("sid-1", "{\"hello\":\"world\"}", ttl, user42, false);
      assertThat(store.read("sid-1", ttl)).isEqualTo("{\"hello\":\"world\"}");

      // Update existing session
      store.write("sid-1", "{\"hello\":\"updated\"}", ttl, user42, true);
      assertThat(store.read("sid-1", ttl)).isEqualTo("{\"hello\":\"updated\"}");

      // Destroyed session must not be resurrected by existing=true write
      store.destroy("sid-1");
      assertThat(store.read("sid-1", ttl)).isNull();
      store.write("sid-1", "{\"resurrected\":true}", ttl, user42, true);
      assertThat(store.read("sid-1", ttl)).isNull();

      // destroyOthers removes all other sessions for user 42 while keeping active one
      store.write("sid-a", "{\"device\":\"phone\"}", ttl, user42, false);
      store.write("sid-b", "{\"device\":\"laptop\"}", ttl, user42, false);
      store.write("sid-c", "{\"device\":\"tablet\"}", ttl, user42, false);
      store.destroyOthers("42", "sid-b");
      assertThat(store.read("sid-a", ttl)).isNull();
      assertThat(store.read("sid-b", ttl)).isEqualTo("{\"device\":\"laptop\"}");
      assertThat(store.read("sid-c", ttl)).isNull();
    }
  }

  @Test
  void redisSessionsBootIntegratesWithStartSessionMiddleware(@TempDir Path dir) throws Exception {
    try (EphemeralRedis redis = EphemeralRedis.start(dir);
        Application app = Application.configure(Env.of(Map.of(
                "REDIS_URL", redis.url(),
                "SESSION_LIFETIME", "30m")))
            .withServices(RedisClient.KEY, RedisClient::boot)
            .withServices(SessionManager.KEY, RedisSessions::boot)
            .withMiddleware(m -> m.append(new StartSession()))
            .withRouting(router -> {
              router.post("/set", req -> {
                Session.current().put("role", "admin");
                return Response.text("ok");
              });
              router.get("/get", req -> {
                String role = Session.current().get("role", String.class);
                return Response.text(role == null ? "none" : role);
              });
            })
            .build()) {
      TestClient client = TestClient.of(app);
      assertThat(client.post("/set", "").status()).isEqualTo(200);
      assertThat(client.get("/get").text()).isEqualTo("admin");
    }
  }
}
