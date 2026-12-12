package io.belac.larajava.hash;

import com.fasterxml.jackson.annotation.JsonFormat;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ser.Serializers;

/// Supplies [RedactedHashSerializer] for [Password] and [PasswordHash].
final class HashSerializers implements Serializers {

  @Override
  public @Nullable ValueSerializer<?> findSerializer(
      SerializationConfig config,
      JavaType type,
      BeanDescription.Supplier beanDescription,
      JsonFormat.Value formatOverrides) {
    Class<?> raw = type.getRawClass();
    if (raw == Password.class || raw == PasswordHash.class) {
      return RedactedHashSerializer.INSTANCE;
    }
    return null;
  }
}
