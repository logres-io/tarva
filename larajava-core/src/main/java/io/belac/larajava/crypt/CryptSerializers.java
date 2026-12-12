package io.belac.larajava.crypt;

import com.fasterxml.jackson.annotation.JsonFormat;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ser.Serializers;

/// Supplies [EncryptedSerializer] for any [Encrypted] value.
final class CryptSerializers implements Serializers {

  @Override
  public @Nullable ValueSerializer<?> findSerializer(
      SerializationConfig config,
      JavaType type,
      BeanDescription.Supplier beanDescription,
      JsonFormat.Value formatOverrides) {
    return Encrypted.class.isAssignableFrom(type.getRawClass())
        ? EncryptedSerializer.INSTANCE
        : null;
  }
}
