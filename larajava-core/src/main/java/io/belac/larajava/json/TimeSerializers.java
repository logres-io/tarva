package io.belac.larajava.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ser.Serializers;

/// Supplies [InstantSerializer] for [Instant] values.
final class TimeSerializers implements Serializers {

  @Override
  public @Nullable ValueSerializer<?> findSerializer(
      SerializationConfig config,
      JavaType type,
      BeanDescription.Supplier beanDescription,
      JsonFormat.Value formatOverrides) {
    return type.getRawClass() == Instant.class ? InstantSerializer.INSTANCE : null;
  }
}
