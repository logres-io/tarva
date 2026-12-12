package io.belac.larajava.database.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ser.Serializers;

/// Gives Jackson a [ModelJsonSerializer] for each record with generated model metadata, and
/// nothing for any other type, which Jackson then writes as usual.
final class ModelSerializers implements Serializers {

  @Override
  public @Nullable ValueSerializer<?> findSerializer(
      SerializationConfig config,
      JavaType type,
      BeanDescription.Supplier beanDescription,
      JsonFormat.Value formatOverrides) {
    Class<?> raw = type.getRawClass();
    if (!raw.isRecord()) {
      return null;
    }
    ModelMeta<?> meta = ModelMetas.find(raw);
    return meta == null ? null : serializer(meta);
  }

  private static <T> ModelJsonSerializer<T> serializer(ModelMeta<T> meta) {
    return new ModelJsonSerializer<>(meta);
  }
}
