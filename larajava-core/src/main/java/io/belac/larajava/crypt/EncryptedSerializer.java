package io.belac.larajava.crypt;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/// Refuses to serialize [Encrypted] values to JSON so secrets cannot accidentally appear in
/// responses (matching Laravel Go and Laravel Rust).
final class EncryptedSerializer extends ValueSerializer<Encrypted<?>> {

  static final EncryptedSerializer INSTANCE = new EncryptedSerializer();

  private EncryptedSerializer() {}

  @Override
  public Class<?> handledType() {
    return Encrypted.class;
  }

  @Override
  public void serialize(Encrypted<?> value, JsonGenerator gen, SerializationContext context) {
    throw new IllegalStateException(
        "Encrypted values cannot be serialized to JSON; exclude the field or pass its plaintext "
            + "value explicitly");
  }
}
