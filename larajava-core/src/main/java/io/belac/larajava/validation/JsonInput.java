package io.belac.larajava.validation;

import io.belac.larajava.http.HttpException;
import io.belac.larajava.json.Json;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

/// Reads a JSON body straight from the application's parser into [InputData], with no
/// intermediate `JsonNode` tree.
final class JsonInput {

  private JsonInput() {}

  /// The body's object. Answers 400 when the body is malformed or is not an object.
  static InputData parse(byte[] body) {
    try (JsonParser p = Json.mapper().createParser(body)) {
      if (p.nextToken() != JsonToken.START_OBJECT) {
        throw HttpException.badRequest("The JSON body must be an object.");
      }
      InputData root = object(p);
      if (p.nextToken() != null) {
        throw malformed();
      }
      return root;
    } catch (JacksonException e) {
      throw malformed();
    }
  }

  private static InputData value(JsonParser p, @Nullable JsonToken t, @Nullable String key) {
    if (t == JsonToken.VALUE_STRING) {
      return InputData.string(p.getString(), key);
    } else if (t == JsonToken.VALUE_NUMBER_INT || t == JsonToken.VALUE_NUMBER_FLOAT) {
      return InputData.number(p.getString());
    } else if (t == JsonToken.VALUE_TRUE) {
      return InputData.TRUE;
    } else if (t == JsonToken.VALUE_FALSE) {
      return InputData.FALSE;
    } else if (t == JsonToken.VALUE_NULL) {
      return InputData.NULL_VALUE;
    } else if (t == JsonToken.START_OBJECT) {
      return object(p);
    } else if (t == JsonToken.START_ARRAY) {
      return list(p, key);
    }
    throw malformed();
  }

  /// The object whose `{` was just read.
  private static InputData object(JsonParser p) {
    String[] keys = new String[8];
    InputData[] values = new InputData[8];
    int n = 0;
    JsonToken t;
    while ((t = p.nextToken()) == JsonToken.PROPERTY_NAME) {
      String name = p.currentName();
      if (n == keys.length) {
        keys = Arrays.copyOf(keys, n * 2);
        values = Arrays.copyOf(values, n * 2);
      }
      keys[n] = name;
      values[n] = value(p, p.nextToken(), name);
      n++;
    }
    if (t != JsonToken.END_OBJECT) {
      throw malformed();
    }
    return InputData.object(keys, values, n);
  }

  /// The list whose `[` was just read; `key` is the list's own field name.
  private static InputData list(JsonParser p, @Nullable String key) {
    InputData[] items = new InputData[4];
    int n = 0;
    JsonToken t;
    while ((t = p.nextToken()) != JsonToken.END_ARRAY) {
      if (t == null) {
        throw malformed();
      }
      if (n == items.length) {
        items = Arrays.copyOf(items, n * 2);
      }
      items[n++] = value(p, t, key);
    }
    return InputData.list(items, n);
  }

  private static HttpException malformed() {
    return HttpException.badRequest("The JSON body is malformed.");
  }
}
