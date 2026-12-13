package io.belac.larajava.database.pagination;

import io.belac.larajava.ValueBased;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Opaque keyset pagination cursor encoded as URL-safe Base64 JSON (matching Laravel's
/// `Cursor` wire format with `_pointsToNextItems`).
@ValueBased
public record Cursor(Map<String, @Nullable Object> parameters, boolean pointsToNextItems) {

  private static final String POINTS_TO_NEXT = "_pointsToNextItems";

  public Cursor {
    parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
  }

  public static Cursor of(Map<String, @Nullable Object> parameters, boolean pointsToNextItems) {
    return new Cursor(parameters, pointsToNextItems);
  }

  /// The stored parameter for `column`, or null.
  public @Nullable Object parameter(String column) {
    return parameters.get(column);
  }

  /// Encodes this cursor as an opaque URL-safe Base64 token.
  public String encode() {
    Map<String, @Nullable Object> payload = new LinkedHashMap<>(parameters.size() + 1);
    for (Map.Entry<String, @Nullable Object> e : parameters.entrySet()) {
      payload.put(e.getKey(), encodeValue(e.getValue()));
    }
    payload.put(POINTS_TO_NEXT, pointsToNextItems);
    byte[] json = Json.bytes(payload);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
  }

  /// Decodes an opaque Base64 cursor string, returning `null` when absent or malformed.
  public static @Nullable Cursor decode(@Nullable String encoded) {
    if (encoded == null || encoded.isBlank()) {
      return null;
    }
    try {
      byte[] raw = Base64.getUrlDecoder().decode(encoded.strip());
      JsonNode root = Json.mapper().readTree(raw);
      if (!root.isObject() || !root.has(POINTS_TO_NEXT) || !root.get(POINTS_TO_NEXT).isBoolean()) {
        return null;
      }
      boolean next = root.get(POINTS_TO_NEXT).booleanValue();
      Map<String, @Nullable Object> params = new LinkedHashMap<>();
      for (Map.Entry<String, JsonNode> entry : root.properties()) {
        String key = entry.getKey();
        if (key.equals(POINTS_TO_NEXT)) {
          continue;
        }
        params.put(key, decodeValue(entry.getValue()));
      }
      return new Cursor(params, next);
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static @Nullable Object encodeValue(@Nullable Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof Instant i) {
      return i.toString();
    }
    if (value instanceof LocalDate d) {
      return d.toString();
    }
    if (value instanceof LocalDateTime dt) {
      return dt.toString();
    }
    if (value instanceof UUID u) {
      return u.toString();
    }
    if (value instanceof byte[] b) {
      return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
    return value;
  }

  private static @Nullable Object decodeValue(JsonNode node) {
    if (node.isNull()) {
      return null;
    }
    if (node.isIntegralNumber()) {
      return node.longValue();
    }
    if (node.isFloatingPointNumber()) {
      return node.doubleValue();
    }
    if (node.isBoolean()) {
      return node.booleanValue();
    }
    if (node.isString()) {
      return node.stringValue();
    }
    return node.toString();
  }

  @Override
  public String toString() {
    return "Cursor[next=" + pointsToNextItems + ", keys=" + parameters.keySet() + "]";
  }
}
