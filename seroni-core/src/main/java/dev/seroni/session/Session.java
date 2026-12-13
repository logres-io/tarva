package dev.seroni.session;

import dev.seroni.http.Request;
import dev.seroni.json.Json;
import dev.seroni.validation.InputData;
import dev.seroni.validation.ValidationErrors;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Per-request mutable HTTP session, bound through [ScopedValue] by [StartSession].
///
/// Supports dot notation for nested keys (`settings.theme`), typed deserialization through
/// [#get(String, Class)], one-request flash data, CSRF tokens, and safe ID regeneration.
public final class Session {

  /// The session bound to the current request scope by [StartSession].
  public static final ScopedValue<Session> CURRENT = ScopedValue.newInstance();

  static final String TOKEN_KEY = "_token";
  static final String FLASH_KEY = "_flash";
  static final String FLASH_NEW = "new";
  static final String FLASH_OLD = "old";
  static final String PREVIOUS_KEY = "_previous";
  static final String ERRORS_KEY = "_errors";
  static final String OLD_INPUT_KEY = "_old_input";
  static final String USER_ID_KEY = "_user_id";

  private static final Set<String> SENSITIVE_INPUT_KEYS =
      Set.of("password", "password_confirmation", "current_password", "_token");
  private static final SecureRandom RANDOM = new SecureRandom();

  private String id;
  private final Map<String, @Nullable Object> data;
  private boolean existing;
  private boolean dirty;
  private final List<String> destroyedIds = new ArrayList<>(1);

  Session(String id, Map<String, @Nullable Object> data, boolean existing) {
    this.id = id;
    this.data = new LinkedHashMap<>(data);
    this.existing = existing;
    if (!this.data.containsKey(TOKEN_KEY)) {
      this.data.put(TOKEN_KEY, generateToken());
      this.dirty = true;
    }
  }

  /// Whether a session is bound to the current request scope.
  public static boolean isBound() {
    return CURRENT.isBound();
  }

  /// The current request's session; fails on stateless routes without [StartSession].
  public static Session current() {
    if (!CURRENT.isBound()) {
      throw new IllegalStateException(
          "no session in scope: add StartSession middleware to this route");
    }
    return CURRENT.get();
  }

  /// Generates a cryptographically random 40-character URL-safe session identifier or CSRF token.
  public static String generateToken() {
    byte[] bytes = new byte[30];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public String id() {
    return id;
  }

  /// The session's CSRF token.
  public String token() {
    Object v = data.get(TOKEN_KEY);
    if (v instanceof String s && !s.isEmpty()) {
      return s;
    }
    String fresh = generateToken();
    data.put(TOKEN_KEY, fresh);
    dirty = true;
    return fresh;
  }

  /// Replaces the CSRF token with a fresh random value.
  public void regenerateToken() {
    data.put(TOKEN_KEY, generateToken());
    dirty = true;
  }

  /// The raw stored value at `key` (supports dot notation), or `null` when missing.
  public @Nullable Object get(String key) {
    return getPath(data, key);
  }

  /// Retrieves the value at `key` (supports dot notation) converted to `type`, or `null` if missing
  /// or if the stored value cannot be converted to `type`.
  public <T> @Nullable T get(String key, Class<T> type) {
    Object raw = getPath(data, key);
    if (raw == null) {
      return null;
    }
    if (type.isInstance(raw)) {
      return type.cast(raw);
    }
    try {
      return Json.mapper().convertValue(raw, type);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  /// Shorthand for `get(key, String.class)`.
  public @Nullable String string(String key) {
    return get(key, String.class);
  }

  /// Whether `key` is present and not `null` (supports dot notation).
  public boolean has(String key) {
    return getPath(data, key) != null;
  }

  /// Whether `key` exists in the session, even if its value is `null` (supports dot notation).
  public boolean exists(String key) {
    return existsPath(data, key);
  }

  /// Stores `value` at `key` (supports dot notation, creating nested maps automatically).
  public void put(String key, @Nullable Object value) {
    putPath(data, key, value);
    dirty = true;
  }

  /// Retrieves the value at `key` as `type` and removes it from the session in one step.
  public <T> @Nullable T pull(String key, Class<T> type) {
    T value = get(key, type);
    forget(key);
    return value;
  }

  /// Returns a copy of every item in the session.
  public Map<String, @Nullable Object> all() {
    Map<String, @Nullable Object> copy = new LinkedHashMap<>(data.size());
    for (Map.Entry<String, @Nullable Object> entry : data.entrySet()) {
      if (!FLASH_KEY.equals(entry.getKey())) {
        copy.put(entry.getKey(), entry.getValue());
      }
    }
    return Collections.unmodifiableMap(copy);
  }

  /// Stores a value for the current request and the next request, after which it is removed.
  public void flash(String key, @Nullable Object value) {
    put(key, value);
    List<String> fresh = flashList(FLASH_NEW);
    if (!fresh.contains(key)) {
      fresh.add(key);
    }
    flashList(FLASH_OLD).remove(key);
    dirty = true;
  }

  /// Stores a value for the current request only (removed when the session is saved).
  public void now(String key, @Nullable Object value) {
    put(key, value);
    List<String> old = flashList(FLASH_OLD);
    if (!old.contains(key)) {
      old.add(key);
    }
    flashList(FLASH_NEW).remove(key);
    dirty = true;
  }

  /// Keeps all flash data from the previous request alive for one more request.
  public void reflash() {
    List<String> old = flashList(FLASH_OLD);
    List<String> fresh = flashList(FLASH_NEW);
    for (String key : old) {
      if (!fresh.contains(key)) {
        fresh.add(key);
      }
    }
    old.clear();
    dirty = true;
  }

  /// Keeps specific flash keys from the previous request alive for one more request.
  public void keep(String... keys) {
    List<String> old = flashList(FLASH_OLD);
    List<String> fresh = flashList(FLASH_NEW);
    for (String key : keys) {
      if (old.remove(key) && !fresh.contains(key)) {
        fresh.add(key);
      }
    }
    dirty = true;
  }

  /// Removes one or more keys (supports dot notation).
  public void forget(String... keys) {
    for (String key : keys) {
      removePath(data, key);
    }
    dirty = true;
  }

  /// Clears all user data from the session while preserving the CSRF token.
  public void flush() {
    String csrf = token();
    data.clear();
    data.put(TOKEN_KEY, csrf);
    dirty = true;
  }

  /// Generates a new session ID and CSRF token while keeping existing session data. The old ID is
  /// destroyed in server-side stores when saved.
  public void regenerate() {
    destroyedIds.add(id);
    id = generateToken();
    existing = false;
    regenerateToken();
    dirty = true;
  }

  /// Clears all session data and generates a new session ID and CSRF token (used on logout).
  public void invalidate() {
    destroyedIds.add(id);
    id = generateToken();
    existing = false;
    data.clear();
    data.put(TOKEN_KEY, generateToken());
    dirty = true;
  }

  /// The last non-JSON GET URL visited in this session, or `null`.
  public @Nullable String previousUrl() {
    return string(PREVIOUS_KEY + ".url");
  }

  void setPreviousUrl(String url) {
    put(PREVIOUS_KEY + ".url", url);
  }

  /// Flashes validation errors for the next request.
  public void flashErrors(ValidationErrors errors) {
    flashErrors("default", errors);
  }

  /// Flashes validation errors into the named `bag` (`"default"` uses the standard `_errors` key).
  public void flashErrors(String bag, ValidationErrors errors) {
    String key = "default".equals(bag) || bag.isEmpty() ? ERRORS_KEY : ERRORS_KEY + "." + bag;
    flash(key, errors.asMap());
  }

  /// Flashes a single validation error message for `field` for the next request.
  public void flashError(String field, String message) {
    ValidationErrors current = errors();
    current.add(field, message);
    flashErrors(current);
  }

  /// Validation errors flashed on the previous (or current) request; empty if none.
  public ValidationErrors errors() {
    return errors("default");
  }

  /// Validation errors flashed in the named `bag`; empty if none.
  public ValidationErrors errors(String bag) {
    String key = "default".equals(bag) || bag.isEmpty() ? ERRORS_KEY : ERRORS_KEY + "." + bag;
    ValidationErrors out = new ValidationErrors();
    Object raw = get(key);
    if (raw instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        if (entry.getKey() instanceof String field && entry.getValue() instanceof List<?> list) {
          for (Object msg : list) {
            if (msg != null) {
              out.add(field, msg.toString());
            }
          }
        }
      }
    }
    return out;
  }

  /// Flashes sanitized request input for the next request, stripping password and CSRF fields.
  public void flashInput(Request request) {
    InputData input = InputData.of(request);
    Map<String, @Nullable Object> sanitized = toFlashableMap(input);
    flash(OLD_INPUT_KEY, sanitized);
  }

  /// Reads an old input value flashed from a previous form submission, or `null`.
  public @Nullable String old(String key) {
    return string(OLD_INPUT_KEY + "." + key);
  }

  /// Reads a typed old input value flashed from a previous form submission, or `null`.
  public <T> @Nullable T old(String key, Class<T> type) {
    return get(OLD_INPUT_KEY + "." + key, type);
  }

  /// Associates a signed-in user ID with this session for active-device tracking.
  public void setUserId(@Nullable String newUserId) {
    if (newUserId == null) {
      data.remove(USER_ID_KEY);
    } else {
      data.put(USER_ID_KEY, newUserId);
    }
    this.dirty = true;
  }

  public @Nullable String userId() {
    Object raw = data.get(USER_ID_KEY);
    return raw instanceof String s ? s : null;
  }

  // ---- Internal lifecycle for StartSession / SessionManager --------------------------------

  /// Ages flash keys at the end of a request: removes expired `old` keys and promotes `new` -> `old`.
  void ageFlashData() {
    List<String> old = flashList(FLASH_OLD);
    List<String> fresh = flashList(FLASH_NEW);
    Set<String> keepSet = new LinkedHashSet<>(fresh);
    for (String key : old) {
      if (!keepSet.contains(key)) {
        removePath(data, key);
      }
    }
    if (fresh.isEmpty()) {
      data.remove(FLASH_KEY);
    } else {
      Map<String, Object> nextFlash = new LinkedHashMap<>(2);
      nextFlash.put(FLASH_NEW, new ArrayList<String>());
      nextFlash.put(FLASH_OLD, new ArrayList<>(fresh));
      data.put(FLASH_KEY, nextFlash);
    }
  }

  Map<String, @Nullable Object> rawData() {
    return data;
  }

  boolean isExisting() {
    return existing;
  }

  boolean isDirty() {
    return dirty;
  }

  List<String> destroyedIds() {
    return destroyedIds;
  }

  @SuppressWarnings("unchecked")
  private List<String> flashList(String bucket) {
    Object rawFlash = data.get(FLASH_KEY);
    Map<String, Object> flash;
    if (rawFlash instanceof Map<?, ?> m) {
      flash = (Map<String, Object>) m;
    } else {
      flash = new LinkedHashMap<>(2);
      data.put(FLASH_KEY, flash);
    }
    Object rawList = flash.get(bucket);
    if (rawList instanceof List<?> list) {
      return (List<String>) list;
    }
    List<String> created = new ArrayList<>();
    flash.put(bucket, created);
    return created;
  }

  private static @Nullable Object getPath(Map<String, @Nullable Object> root, String key) {
    if (root.containsKey(key)) {
      return root.get(key);
    }
    int dot = key.indexOf('.');
    if (dot < 0) {
      return null;
    }
    Object current = root;
    int start = 0;
    while (current instanceof Map<?, ?> map) {
      dot = key.indexOf('.', start);
      if (dot < 0) {
        return map.get(key.substring(start));
      }
      current = map.get(key.substring(start, dot));
      start = dot + 1;
    }
    return null;
  }

  private static boolean existsPath(Map<String, @Nullable Object> root, String key) {
    if (root.containsKey(key)) {
      return true;
    }
    int dot = key.indexOf('.');
    if (dot < 0) {
      return false;
    }
    Object current = root;
    int start = 0;
    while (current instanceof Map<?, ?> map) {
      dot = key.indexOf('.', start);
      if (dot < 0) {
        return map.containsKey(key.substring(start));
      }
      String segment = key.substring(start, dot);
      if (!map.containsKey(segment)) {
        return false;
      }
      current = map.get(segment);
      start = dot + 1;
    }
    return false;
  }

  @SuppressWarnings("unchecked")
  private static void putPath(
      Map<String, @Nullable Object> root, String key, @Nullable Object value) {
    int dot = key.indexOf('.');
    if (dot < 0) {
      root.put(key, value);
      return;
    }
    Map<String, @Nullable Object> current = root;
    int start = 0;
    while (true) {
      dot = key.indexOf('.', start);
      if (dot < 0) {
        current.put(key.substring(start), value);
        return;
      }
      String segment = key.substring(start, dot);
      Object next = current.get(segment);
      Map<String, @Nullable Object> nextMap;
      if (next instanceof Map<?, ?> m) {
        nextMap = (Map<String, @Nullable Object>) m;
      } else {
        nextMap = new LinkedHashMap<>();
        current.put(segment, nextMap);
      }
      current = nextMap;
      start = dot + 1;
    }
  }

  @SuppressWarnings("unchecked")
  private static void removePath(Map<String, @Nullable Object> root, String key) {
    if (root.containsKey(key)) {
      root.remove(key);
      return;
    }
    int dot = key.indexOf('.');
    if (dot < 0) {
      return;
    }
    Map<String, @Nullable Object> current = root;
    int start = 0;
    while (true) {
      dot = key.indexOf('.', start);
      if (dot < 0) {
        current.remove(key.substring(start));
        return;
      }
      Object next = current.get(key.substring(start, dot));
      if (!(next instanceof Map<?, ?> m)) {
        return;
      }
      current = (Map<String, @Nullable Object>) m;
      start = dot + 1;
    }
  }

  private static Map<String, @Nullable Object> toFlashableMap(InputData input) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    if (!input.isObject()) {
      return out;
    }
    for (String key : input.keys()) {
      if (SENSITIVE_INPUT_KEYS.contains(key)) {
        continue;
      }
      InputData child = input.get(key);
      if (child != null) {
        out.put(key, toJavaValue(child));
      }
    }
    return out;
  }

  private static @Nullable Object toJavaValue(InputData node) {
    if (node.isNull()) {
      return null;
    }
    if (node.isScalar()) {
      return node.text();
    }
    if (node.isList()) {
      List<@Nullable Object> list = new ArrayList<>(node.size());
      for (int i = 0; i < node.size(); i++) {
        InputData item = node.item(i);
        list.add(item == null ? null : toJavaValue(item));
      }
      return list;
    }
    return toFlashableMap(node);
  }
}
