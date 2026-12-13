package dev.seroni.crypto.pq;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable key ring holding one active signing keypair plus any previous/grace-period keys for
/// zero-downtime key rotation and JWKS publication.
public final class SigningKeyRing {

  private final SigningKeyPair active;
  private final Map<String, SigningKeyPair> byKid;

  private SigningKeyRing(SigningKeyPair active, Map<String, SigningKeyPair> byKid) {
    this.active = active;
    this.byKid = Collections.unmodifiableMap(byKid);
  }

  public static SigningKeyRing of(SigningKeyPair active, SigningKeyPair... previous) {
    Map<String, SigningKeyPair> map = new LinkedHashMap<>();
    map.put(active.kid(), active);
    for (SigningKeyPair prev : previous) {
      map.putIfAbsent(prev.kid(), prev);
    }
    return new SigningKeyRing(active, map);
  }

  public SigningKeyPair active() {
    return active;
  }

  public @Nullable SigningKeyPair find(String kid) {
    return byKid.get(kid);
  }

  public List<SigningKeyPair> all() {
    return List.copyOf(byKid.values());
  }

  /// Rotates to `next` as the active signing key while keeping all existing keys available for
  /// verification.
  public SigningKeyRing rotate(SigningKeyPair next) {
    Map<String, SigningKeyPair> map = new LinkedHashMap<>();
    map.put(next.kid(), next);
    for (Map.Entry<String, SigningKeyPair> entry : byKid.entrySet()) {
      map.putIfAbsent(entry.getKey(), entry.getValue().publicOnly());
    }
    return new SigningKeyRing(next, map);
  }

  /// Retires a non-active key from verification.
  public SigningKeyRing revoke(String kid) {
    if (active.kid().equals(kid)) {
      throw new IllegalArgumentException("cannot revoke the active signing key '" + kid + "'");
    }
    Map<String, SigningKeyPair> map = new LinkedHashMap<>(byKid);
    map.remove(kid);
    return new SigningKeyRing(active, map);
  }

  /// Publishes every key's public JWK as a standard JWKS object (`{"keys": [...]}`).
  public Map<String, Object> toJwks() {
    List<Map<String, Object>> list = new ArrayList<>(byKid.size());
    for (SigningKeyPair kp : byKid.values()) {
      list.add(kp.toJwk());
    }
    return Map.of("keys", list);
  }

  /// Parses a verify-only [SigningKeyRing] from a JWKS map emitted by [#toJwks()].
  @SuppressWarnings("unchecked")
  public static SigningKeyRing fromJwks(Map<String, ?> jwks) {
    Object raw = jwks.get("keys");
    if (!(raw instanceof List<?> list) || list.isEmpty()) {
      throw new IllegalArgumentException("JWKS must contain a non-empty 'keys' array");
    }
    List<SigningKeyPair> parsed = new ArrayList<>(list.size());
    for (Object item : list) {
      if (item instanceof Map<?, ?> map) {
        parsed.add(SigningKeyPair.fromJwk((Map<String, ?>) map));
      }
    }
    if (parsed.isEmpty()) {
      throw new IllegalArgumentException("JWKS contained no valid keys");
    }
    SigningKeyPair first = parsed.getFirst();
    SigningKeyPair[] rest = parsed.subList(1, parsed.size()).toArray(new SigningKeyPair[0]);
    return SigningKeyRing.of(first, rest);
  }
}
