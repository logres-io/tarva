package io.belac.larajava.redis;

import io.belac.larajava.session.SessionIdentity;
import io.belac.larajava.session.SessionStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Redis-backed [SessionStore] using millisecond TTLs, atomic `XX` updates for existing sessions
/// (so concurrently logged-out sessions are never resurrected), and per-user session sets for
/// [#destroyOthers(String, String)].
public final class RedisSessionStore implements SessionStore {

  private static final String WRITE_SCRIPT = """
      if ARGV[3] == '1' and redis.call('EXISTS', KEYS[1]) == 0 then
        return 0
      end
      redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
      if ARGV[4] ~= '' then
        redis.call('SADD', KEYS[2], ARGV[4])
        local cur = redis.call('PTTL', KEYS[2])
        local ttl = tonumber(ARGV[2])
        if cur < ttl then
          redis.call('PEXPIRE', KEYS[2], ttl)
        end
      end
      return 1
      """;

  private static final String DESTROY_OTHERS_SCRIPT = """
      local members = redis.call('SMEMBERS', KEYS[1])
      local removed = 0
      for _, sid in ipairs(members) do
        if sid ~= ARGV[1] then
          redis.call('DEL', ARGV[2] .. sid)
          redis.call('SREM', KEYS[1], sid)
          removed = removed + 1
        end
      end
      return removed
      """;

  private final RedisClient client;
  private final String prefix;

  public RedisSessionStore(RedisClient client) {
    this(client, "larajava");
  }

  public RedisSessionStore(RedisClient client, String prefix) {
    this.client = client;
    this.prefix = prefix.isEmpty() ? "larajava" : prefix;
  }

  @Override
  public @Nullable String read(String id, Duration lifetime) {
    byte[] raw = client.get(sessionKey(id));
    return raw == null ? null : new String(raw, StandardCharsets.UTF_8);
  }

  @Override
  public void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing) {
    long ttlMs = Math.max(1L, lifetime.toMillis());
    String userId = identity.userId();
    String userKey = userId != null && !userId.isEmpty() ? userKey(userId) : "";
    String sidArg = userKey.isEmpty() ? "" : id;
    client.eval(
        WRITE_SCRIPT,
        List.of(sessionKey(id), userKey.isEmpty() ? sessionKey(id) : userKey),
        List.of(payload, Long.toString(ttlMs), existing ? "1" : "0", sidArg));
  }

  @Override
  public void destroy(String id) {
    client.del(sessionKey(id));
  }

  @Override
  public void destroyOthers(String userId, String keepSessionId) {
    client.eval(
        DESTROY_OTHERS_SCRIPT,
        List.of(userKey(userId)),
        List.of(keepSessionId, sessionKey("")));
  }

  private String sessionKey(String id) {
    return prefix + ":session:" + id;
  }

  private String userKey(String userId) {
    return prefix + ":user_sessions:" + userId;
  }
}
