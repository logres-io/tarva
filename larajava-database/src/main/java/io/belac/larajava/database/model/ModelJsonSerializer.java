package io.belac.larajava.database.model;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/// Writes one model class through its generated [ModelMeta#writeJson]. Jackson makes one per
/// model class and caches it.
final class ModelJsonSerializer<T> extends ValueSerializer<T> {

  private final ModelMeta<T> meta;

  ModelJsonSerializer(ModelMeta<T> meta) {
    this.meta = meta;
  }

  @Override
  public Class<?> handledType() {
    return meta.type();
  }

  @Override
  public void serialize(T model, JsonGenerator gen, SerializationContext context) {
    gen.writeStartObject(model);
    meta.writeJson(model, new ModelJsonWriter(gen, context));
    gen.writeEndObject();
  }
}
