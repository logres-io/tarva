package io.belac.larajava.session;

import io.belac.larajava.config.ConfigException;
import io.belac.larajava.crypt.DecryptException;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.Request;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/// Loads, saves and encodes sessions for [StartSession] and tests.
///
/// Register once at boot:
/// ```java
/// Application.configure()
///     .withServices(Encrypter.KEY, Encrypter::boot)
///     .withServices(SessionManager.KEY, SessionManager::boot)
/// ```
public final class SessionManager {

  /// The service key read by [StartSession], [io.belac.larajava.http.PreventRequestForgery] and
  /// test helpers.
  public static final ServiceKey<SessionManager> KEY = ServiceKey.create("session");

  static final int MAX_COOKIE_BYTES = 4096;

  private static final Logger LOG = LoggerFactory.getLogger(SessionManager.class);

  private final SessionConfig config;
  private final SessionStore store;
  private final @Nullable Encrypter encrypter;
  private final InstantSource clock;
  private final boolean strictCookieLimit;
  private final boolean cookieDriver;

  private SessionManager(
      SessionConfig config,
      SessionStore store,
      @Nullable Encrypter encrypter,
      InstantSource clock,
      boolean strictCookieLimit) {
    this.config = config;
    this.store = store;
    this.encrypter = encrypter;
    this.clock = clock;
    this.strictCookieLimit = strictCookieLimit;
    this.cookieDriver = store == CookieSessionStore.INSTANCE;
    if ((cookieDriver || config.encrypt()) && encrypter == null) {
      throw new ConfigException(
          "encrypted or cookie sessions require Encrypter: register Encrypter.KEY before "
              + "SessionManager.KEY");
    }
  }

  /// Boots the session manager from config using a built-in driver (`cookie`, `memory`, `file`).
  public static SessionManager boot(BootContext ctx) {
    SessionConfig config = SessionConfig.from(ctx.config());
    SessionStore store = builtInStore(config, ctx.clock());
    return bootWithStore(ctx, config, store);
  }

  /// Boots the session manager with a custom [SessionStore] (such as `DatabaseSessionStore` or a
  /// Redis/Memcached store).
  public static SessionManager bootWithStore(
      BootContext ctx, SessionConfig config, SessionStore store) {
    Encrypter encrypter = ctx.findService(Encrypter.KEY);
    boolean strict =
        ctx.config().debug() || "testing".equalsIgnoreCase(ctx.config().environment());
    return new SessionManager(config, store, encrypter, ctx.clock(), strict);
  }

  public static SessionManager of(
      SessionConfig config,
      SessionStore store,
      @Nullable Encrypter encrypter,
      InstantSource clock,
      boolean strictCookieLimit) {
    return new SessionManager(config, store, encrypter, clock, strictCookieLimit);
  }

  private static SessionStore builtInStore(SessionConfig config, InstantSource clock) {
    return switch (config.driver().toLowerCase(Locale.ROOT)) {
      case "memory" -> new MemorySessionStore(clock);
      case "file" -> new FileSessionStore(Path.of(config.filesDirectory()), clock);
      case "cookie" -> CookieSessionStore.INSTANCE;
      case "database" -> throw new ConfigException(
          "SESSION_DRIVER=database requires larajava-database: boot SessionManager with "
              + "DatabaseSessions::boot");
      default -> throw new ConfigException(
          "unknown SESSION_DRIVER '" + config.driver()
              + "' (use cookie, memory, file, database, or a custom store)");
    };
  }

  public SessionConfig config() {
    return config;
  }

  public SessionStore store() {
    return store;
  }

  public boolean isCookieDriver() {
    return cookieDriver;
  }

  /// Loads an existing session from the incoming cookie value, or creates a fresh empty session.
  public Session load(@Nullable String cookieValue) {
    if (cookieValue == null || cookieValue.isEmpty()) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
    if (cookieDriver) {
      return loadCookieSession(cookieValue);
    }
    String raw = store.read(cookieValue, config.lifetime());
    if (raw == null) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
    String json = raw;
    if (config.encrypt() && encrypter != null) {
      try {
        json = encrypter.decryptString(raw);
      } catch (DecryptException e) {
        return new Session(Session.generateToken(), Map.of(), false);
      }
    }
    Map<String, @Nullable Object> data = decodeMap(json);
    if (data == null) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
    return new Session(cookieValue, data, true);
  }

  /// Persists the session (and destroys any regenerated/invalidated IDs) and returns the outgoing
  /// session [Cookie].
  public Cookie save(Session session, Request request) {
    for (String oldId : session.destroyedIds()) {
      if (!cookieDriver) {
        store.destroy(oldId);
      }
    }
    session.ageFlashData();
    String cookieValue;
    if (cookieDriver) {
      cookieValue = encodeCookieSession(session);
    } else {
      String payload = Json.string(session.rawData());
      if (config.encrypt() && encrypter != null) {
        payload = encrypter.encryptString(payload);
      }
      SessionIdentity identity = new SessionIdentity(
          session.userId(), request.remoteAddress(), request.header("User-Agent"));
      store.write(session.id(), payload, config.lifetime(), identity, session.isExisting());
      cookieValue = session.id();
    }
    return buildCookie(config.cookieName(), cookieValue, request, true);
  }

  /// Builds a cookie inheriting the session's path, domain, secure, same-site and lifetime defaults.
  public Cookie buildCookie(String name, String value, Request request, boolean httpOnly) {
    Cookie cookie = config.expireOnClose()
        ? Cookie.session(name, value)
        : Cookie.of(name, value, config.lifetime());
    cookie = cookie
        .withPath(config.path())
        .withDomain(config.domain())
        .withSecure(isSecure(request))
        .withHttpOnly(httpOnly)
        .withSameSite(config.sameSite());
    return cookie;
  }

  /// Seeds a session directly into the store (or returns the cookie payload for cookie driver)
  /// for test helpers such as `TestClient.withSession`.
  public String seed(Map<String, @Nullable Object> values) {
    Session session = new Session(Session.generateToken(), values, false);
    if (cookieDriver) {
      return encodeCookieSession(session);
    }
    String payload = Json.string(session.rawData());
    if (config.encrypt() && encrypter != null) {
      payload = encrypter.encryptString(payload);
    }
    store.write(session.id(), payload, config.lifetime(), SessionIdentity.EMPTY, false);
    return session.id();
  }

  /// Reads stored session data by cookie value, for test assertions.
  public Map<String, @Nullable Object> inspect(@Nullable String cookieValue) {
    return load(cookieValue).rawData();
  }

  public void maybeCollectGarbage() {
    if (!cookieDriver && config.lottery().wins()) {
      try {
        store.collectGarbage(config.lifetime());
      } catch (RuntimeException e) {
        LOG.atWarn().setMessage("session garbage collection failed").setCause(e).log();
      }
    }
  }

  private Session loadCookieSession(String cookieValue) {
    if (encrypter == null) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
    String decrypted;
    try {
      decrypted = encrypter.decryptString(cookieValue);
    } catch (DecryptException e) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
    try {
      JsonNode root = Json.tree(decrypted.getBytes(StandardCharsets.UTF_8));
      if (root == null || !root.isObject()) {
        return new Session(Session.generateToken(), Map.of(), false);
      }
      JsonNode exp = root.get("expires_at");
      if (exp == null || !exp.isNumber()) {
        return new Session(Session.generateToken(), Map.of(), false);
      }
      if (Instant.ofEpochSecond(exp.asLong()).isBefore(clock.instant())) {
        return new Session(Session.generateToken(), Map.of(), false);
      }
      JsonNode dataNode = root.get("data");
      if (dataNode == null || !dataNode.isObject()) {
        return new Session(Session.generateToken(), Map.of(), false);
      }
      @SuppressWarnings("unchecked")
      Map<String, @Nullable Object> data = Json.mapper().convertValue(dataNode, Map.class);
      String id = root.has("id") && root.get("id").isString()
          ? root.get("id").asString()
          : Session.generateToken();
      return new Session(id, data, true);
    } catch (JacksonException | IllegalArgumentException e) {
      return new Session(Session.generateToken(), Map.of(), false);
    }
  }

  private String encodeCookieSession(Session session) {
    if (encrypter == null) {
      throw new IllegalStateException("cookie session driver requires Encrypter");
    }
    Map<String, Object> envelope = new LinkedHashMap<>(3);
    envelope.put("id", session.id());
    envelope.put("expires_at", clock.instant().plus(config.lifetime()).getEpochSecond());
    envelope.put("data", session.rawData());
    String encrypted = encrypter.encryptString(Json.string(envelope));
    if (encrypted.length() > MAX_COOKIE_BYTES) {
      if (strictCookieLimit) {
        throw new IllegalStateException(
            "session cookie exceeds the 4096-byte browser limit (" + encrypted.length()
                + " bytes); store less data or switch SESSION_DRIVER to database");
      }
      LOG.atWarn()
          .setMessage("session cookie exceeds 4096-byte browser limit")
          .addKeyValue("bytes", encrypted.length())
          .log();
    }
    return encrypted;
  }

  @SuppressWarnings("unchecked")
  private static @Nullable Map<String, @Nullable Object> decodeMap(String json) {
    try {
      return Json.read(json.getBytes(StandardCharsets.UTF_8), Map.class);
    } catch (JacksonException e) {
      return null;
    }
  }

  private boolean isSecure(Request request) {
    if (config.secureCookie() != null) {
      return config.secureCookie();
    }
    if (config.appUrlHttps()) {
      return true;
    }
    String proto = request.header("X-Forwarded-Proto");
    return proto != null && "https".equalsIgnoreCase(proto.strip());
  }
}
