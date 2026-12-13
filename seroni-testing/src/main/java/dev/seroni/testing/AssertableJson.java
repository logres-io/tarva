package dev.seroni.testing;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Fluent JSON assertion builder matching Laravel's `AssertableJson` (`assertJson(json -> ...)`).
///
/// Tracks interacted object keys and verifies that no unexpected keys were left unasserted unless
/// [#etc()] is called.
public final class AssertableJson {

  private final JsonNode root;
  private final String pathPrefix;
  private final Set<String> interacted = new LinkedHashSet<>();
  private boolean allowEtc;

  AssertableJson(JsonNode root, String pathPrefix) {
    this.root = root;
    this.pathPrefix = pathPrefix;
  }

  public AssertableJson has(String key) {
    JsonNode child = resolve(key);
    if (child == null) {
      fail("expected JSON key '" + fullPath(key) + "' to exist");
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson has(String key, int expectedCount) {
    JsonNode child = resolve(key);
    if (child == null || (!child.isArray() && !child.isObject())) {
      fail("expected JSON key '" + fullPath(key) + "' to be an array or object");
    }
    if (child.size() != expectedCount) {
      fail(
          "expected JSON key '"
              + fullPath(key)
              + "' to have size "
              + expectedCount
              + " but got "
              + child.size());
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson has(String key, Consumer<AssertableJson> nested) {
    JsonNode child = resolve(key);
    if (child == null) {
      fail("expected JSON key '" + fullPath(key) + "' to exist");
    }
    markInteracted(key);
    AssertableJson sub = new AssertableJson(child, fullPath(key));
    nested.accept(sub);
    sub.verifyInteracted();
    return this;
  }

  public AssertableJson hasAll(String... keys) {
    for (String key : keys) {
      has(key);
    }
    return this;
  }

  public AssertableJson missing(String key) {
    if (resolve(key) != null) {
      fail("expected JSON key '" + fullPath(key) + "' to be missing");
    }
    return this;
  }

  public AssertableJson missingAll(String... keys) {
    for (String key : keys) {
      missing(key);
    }
    return this;
  }

  public AssertableJson where(String key, @Nullable Object expected) {
    JsonNode actual = resolve(key);
    if (actual == null) {
      fail("expected JSON key '" + fullPath(key) + "' to equal " + expected + " but it was missing");
    }
    if (!matches(actual, expected)) {
      fail(
          "expected JSON key '"
              + fullPath(key)
              + "' to equal "
              + expected
              + " but got "
              + actual);
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson where(String key, Predicate<JsonNode> predicate) {
    JsonNode actual = resolve(key);
    if (actual == null || !predicate.test(actual)) {
      fail("JSON predicate failed for key '" + fullPath(key) + "' (actual: " + actual + ")");
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson whereNot(String key, @Nullable Object unexpected) {
    JsonNode actual = resolve(key);
    if (actual == null) {
      fail("expected JSON key '" + fullPath(key) + "' to exist");
    }
    if (matches(actual, unexpected)) {
      fail("expected JSON key '" + fullPath(key) + "' not to equal " + unexpected);
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson whereAll(Map<String, @Nullable Object> expected) {
    expected.forEach(this::where);
    return this;
  }

  public AssertableJson whereType(String key, String expectedType) {
    JsonNode actual = resolve(key);
    if (actual == null) {
      fail("expected JSON key '" + fullPath(key) + "' to exist");
    }
    String actualType = jsonType(actual);
    if (!expectedType.equalsIgnoreCase(actualType)) {
      fail(
          "expected JSON key '"
              + fullPath(key)
              + "' to have type '"
              + expectedType
              + "' but got '"
              + actualType
              + "'");
    }
    markInteracted(key);
    return this;
  }

  public AssertableJson count(int expected) {
    if (!root.isArray() && !root.isObject()) {
      fail("expected JSON node at '" + pathPrefix + "' to be an array or object");
    }
    if (root.size() != expected) {
      fail("expected JSON size " + expected + " at '" + pathPrefix + "' but got " + root.size());
    }
    return this;
  }

  public AssertableJson first(Consumer<AssertableJson> nested) {
    if (!root.isArray() || root.isEmpty()) {
      fail("expected non-empty JSON array at '" + pathPrefix + "'");
    }
    AssertableJson sub = new AssertableJson(root.get(0), pathPrefix + "[0]");
    nested.accept(sub);
    sub.verifyInteracted();
    allowEtc = true;
    return this;
  }

  /// Marks remaining unasserted object keys as intentionally ignored.
  public AssertableJson etc() {
    this.allowEtc = true;
    return this;
  }

  void verifyInteracted() {
    if (allowEtc || !root.isObject()) {
      return;
    }
    Set<String> unexpected = new LinkedHashSet<>();
    for (String name : root.propertyNames()) {
      if (!interacted.contains(name)) {
        unexpected.add(name);
      }
    }
    if (!unexpected.isEmpty()) {
      fail(
          "unexpected JSON properties at '"
              + (pathPrefix.isEmpty() ? "$" : pathPrefix)
              + "': "
              + unexpected
              + " (assert them or call .etc())");
    }
  }

  private @Nullable JsonNode resolve(String key) {
    JsonNode current = root;
    for (String part : key.split("\\.")) {
      if (current == null) {
        return null;
      }
      if (current.isArray()) {
        try {
          current = current.get(Integer.parseInt(part));
        } catch (NumberFormatException e) {
          return null;
        }
      } else if (current.isObject()) {
        current = current.get(part);
      } else {
        return null;
      }
    }
    return current;
  }

  private void markInteracted(String key) {
    int dot = key.indexOf('.');
    interacted.add(dot < 0 ? key : key.substring(0, dot));
  }

  private String fullPath(String key) {
    return pathPrefix.isEmpty() ? key : pathPrefix + "." + key;
  }

  private static boolean matches(JsonNode node, @Nullable Object expected) {
    if (expected == null) {
      return node.isNull();
    }
    if (expected instanceof String s) {
      return node.isString() && node.asString().equals(s);
    }
    if (expected instanceof Boolean b) {
      return node.isBoolean() && node.asBoolean() == b;
    }
    if (expected instanceof Integer || expected instanceof Long) {
      return node.isIntegralNumber() && node.asLong() == ((Number) expected).longValue();
    }
    if (expected instanceof Number n) {
      return node.isNumber() && Double.compare(node.asDouble(), n.doubleValue()) == 0;
    }
    return node.toString().equals(String.valueOf(expected));
  }

  private static String jsonType(JsonNode node) {
    if (node.isNull()) {
      return "null";
    }
    if (node.isBoolean()) {
      return "boolean";
    }
    if (node.isIntegralNumber()) {
      return "integer";
    }
    if (node.isNumber()) {
      return "double";
    }
    if (node.isString()) {
      return "string";
    }
    if (node.isArray()) {
      return "array";
    }
    return "object";
  }

  private void fail(String message) {
    throw new AssertionError(message + "\nJSON: " + root);
  }
}
