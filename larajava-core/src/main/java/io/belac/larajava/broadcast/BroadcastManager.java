package io.belac.larajava.broadcast;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.json.Json;
import io.belac.larajava.validation.InputData;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/// Manages broadcast drivers, channel authorization callbacks, Pusher/Reverb HMAC signing, and
/// local [BroadcastHub] delivery.
public final class BroadcastManager implements AutoCloseable {

  public static final ServiceKey<BroadcastManager> KEY = ServiceKey.create("broadcast");
  private static final HexFormat HEX = HexFormat.of();

  private final String appKey;
  private final String appSecret;
  private final String defaultDriver;
  private final BroadcastHub hub = new BroadcastHub();
  private final ConcurrentHashMap<String, Broadcaster> drivers = new ConcurrentHashMap<>();
  private final CopyOnWriteArrayList<ChannelRoute> routes = new CopyOnWriteArrayList<>();
  private volatile @Nullable BroadcastFake fake;

  public BroadcastManager(String appKey, String appSecret, String defaultDriver) {
    this.appKey = appKey;
    this.appSecret = appSecret;
    this.defaultDriver = defaultDriver;
    drivers.put("memory", new MemoryBroadcaster(hub));
    drivers.put("reverb", new MemoryBroadcaster(hub));
    drivers.put("log", new LogBroadcaster());
    drivers.put("null", DiscardBroadcaster.INSTANCE);
    drivers.put("discard", DiscardBroadcaster.INSTANCE);
  }

  public static BroadcastManager boot(BootContext ctx) {
    Config cfg = ctx.config();
    String key = cfg.string("reverb.app-key", "larajava-local-key");
    String secret = cfg.string("reverb.app-secret", cfg.string("app.key", "larajava-local-secret"));
    String driver = cfg.string("broadcast.connection", "reverb").toLowerCase(Locale.ROOT);
    BroadcastManager manager = new BroadcastManager(key, secret, driver);
    ctx.onClose(manager::close);
    return manager;
  }

  public String appKey() {
    return appKey;
  }

  public BroadcastHub hub() {
    return hub;
  }

  public void registerDriver(String name, Broadcaster broadcaster) {
    drivers.put(name.toLowerCase(Locale.ROOT), broadcaster);
  }

  public Broadcaster driver(String name) {
    Broadcaster b = drivers.get(name.toLowerCase(Locale.ROOT));
    if (b == null) {
      throw new IllegalArgumentException("Unknown broadcast driver: " + name);
    }
    return b;
  }

  public Broadcaster driver() {
    return driver(defaultDriver);
  }

  /// Registers a channel authorization rule (e.g. `"orders.{orderId}"`). The pattern is matched
  /// against the channel name with any `private-` or `presence-` prefix removed.
  public void channel(String pattern, ChannelAuthorizer authorizer) {
    routes.add(new ChannelRoute(pattern, authorizer));
  }

  /// Publishes a [ShouldBroadcast] event (respecting `AfterCommit` unless `broadcastImmediately()`).
  public void send(ShouldBroadcast event) {
    send(event, null);
  }

  /// Publishes a [ShouldBroadcast] event excluding `exceptSocketId` (for `toOthers`).
  public void send(ShouldBroadcast event, @Nullable String exceptSocketId) {
    List<String> channelNames = new ArrayList<>(event.broadcastOn().size());
    for (Channel c : event.broadcastOn()) {
      channelNames.add(c.name());
    }
    BroadcastMessage msg = new BroadcastMessage(
        channelNames, event.broadcastAs(), event.broadcastWith(), exceptSocketId);
    publish(msg, event.broadcastImmediately());
  }

  /// Publishes a raw event to one or more channels.
  public void publish(BroadcastMessage message, boolean immediate) {
    if (!immediate && AfterCommit.isActive()) {
      AfterCommit.runOrDefer(() -> deliverNow(message));
    } else {
      deliverNow(message);
    }
  }

  private void deliverNow(BroadcastMessage message) {
    BroadcastFake activeFake = fake;
    if (activeFake != null) {
      activeFake.record(message);
      return;
    }
    driver().publish(message);
  }

  /// HTTP handler for `POST /broadcasting/auth` returning Pusher/Reverb channel auth JSON.
  public Handler authHandler() {
    return this::authorizeRequest;
  }

  public Response authorizeRequest(Request request) {
    InputData input = InputData.of(request);
    String socketId = input.get("socket_id") == null ? null : input.get("socket_id").text();
    String channelName = input.get("channel_name") == null ? null : input.get("channel_name").text();
    if (socketId == null || socketId.isBlank() || channelName == null || channelName.isBlank()) {
      throw HttpException.badRequest("socket_id and channel_name are required.");
    }
    Channel ch = Channel.of(channelName);
    if (!ch.isPrivate() && !ch.isPresence()) {
      throw new HttpException(403, "Channel does not require authorization.");
    }
    String stripped = ch.strippedName();
    for (ChannelRoute route : routes) {
      Map<String, String> params = route.match(stripped);
      if (params == null) {
        continue;
      }
      Object result = route.authorizer().authorize(request, params);
      if (result == null || Boolean.FALSE.equals(result)) {
        throw new HttpException(403, "Unauthorized channel subscription.");
      }
      if (ch.isPresence()) {
        PresenceMember member = toPresenceMember(result);
        Map<String, Object> channelDataObj = new LinkedHashMap<>(4);
        channelDataObj.put("user_id", member.id());
        channelDataObj.put("user_info", member.info());
        String channelData = Json.string(channelDataObj);
        String auth = signAuth(socketId, channelName, channelData);
        Map<String, Object> body = new LinkedHashMap<>(4);
        body.put("auth", auth);
        body.put("channel_data", channelData);
        return Response.json(body);
      }
      return Response.json(Map.of("auth", signAuth(socketId, channelName, null)));
    }
    throw new HttpException(403, "Unauthorized channel subscription.");
  }

  /// Signs a Pusher/Reverb channel auth token: `<appKey>:<hmac-sha256>`.
  public String signAuth(String socketId, String channelName, @Nullable String channelData) {
    String toSign = channelData == null
        ? socketId + ":" + channelName
        : socketId + ":" + channelName + ":" + channelData;
    return appKey + ":" + hmacSha256Hex(toSign);
  }

  /// Verifies a Pusher/Reverb `auth` token using constant-time comparison.
  public boolean verifyAuth(
      String socketId, String channelName, @Nullable String channelData, @Nullable String token) {
    if (token == null || token.isBlank()) {
      return false;
    }
    String expected = signAuth(socketId, channelName, channelData);
    return MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8),
        token.getBytes(StandardCharsets.UTF_8));
  }

  private String hmacSha256Hex(String payload) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HEX.formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 unavailable", e);
    }
  }

  @SuppressWarnings("unchecked")
  private static PresenceMember toPresenceMember(Object result) {
    if (result instanceof PresenceMember pm) {
      return pm;
    }
    if (result instanceof Map<?, ?> map) {
      Object id = map.get("id");
      if (id == null) {
        throw new HttpException(403, "Presence authorizer map must include 'id'.");
      }
      Map<String, @Nullable Object> info = new LinkedHashMap<>();
      for (Map.Entry<?, ?> e : map.entrySet()) {
        if (!"id".equals(e.getKey()) && e.getKey() != null) {
          info.put(e.getKey().toString(), e.getValue());
        }
      }
      return new PresenceMember(id.toString(), info);
    }
    throw new HttpException(403, "Presence channel authorizer must return PresenceMember or Map.");
  }

  void installFake(BroadcastFake f) {
    this.fake = f;
  }

  void clearFake(BroadcastFake f) {
    if (this.fake == f) {
      this.fake = null;
    }
  }

  @Override
  public void close() {
    for (Broadcaster b : drivers.values()) {
      b.close();
    }
  }
}
