package io.belac.larajava.hash;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/// Refuses to serialize [Password] or [PasswordHash] values to JSON.
final class RedactedHashSerializer extends ValueSerializer<Object> {

  static final RedactedHashSerializer INSTANCE = new RedactedHashSerializer();

  private RedactedHashSerializer() {}

  @Override
  public void serialize(Object value, JsonGenerator gen, SerializationContext context) {
    throw new IllegalStateException(
        value.getClass().getSimpleName() + " values cannot be serialized to JSON");
  }
}
