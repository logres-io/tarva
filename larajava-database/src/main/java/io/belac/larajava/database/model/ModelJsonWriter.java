package io.belac.larajava.database.model;

import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;

/// Writes the properties of a model inside its JSON object, for the generated
/// [ModelMeta#writeJson]. Columns are always written (a null as `null`); a relationship or a
/// count only when it is loaded. Values other than strings and primitives go through the
/// application mapper's own serializers (`Instant` as ISO-8601 text, enums by name, `UUID` as
/// text). Nested models are written the same way, by this writer.
public final class ModelJsonWriter {

  private final JsonGenerator gen;
  private final SerializationContext context;

  ModelJsonWriter(JsonGenerator gen, SerializationContext context) {
    this.gen = gen;
    this.context = context;
  }

  /// A `long` column.
  public void column(String name, long value) {
    gen.writeNumberProperty(name, value);
  }

  /// An `int` column.
  public void column(String name, int value) {
    gen.writeNumberProperty(name, value);
  }

  /// A `double` column.
  public void column(String name, double value) {
    gen.writeNumberProperty(name, value);
  }

  /// A `boolean` column.
  public void column(String name, boolean value) {
    gen.writeBooleanProperty(name, value);
  }

  /// Any other column; `null` is written as `null`.
  public void column(String name, @Nullable Object value) {
    if (value == null) {
      gen.writeNullProperty(name);
    } else if (value instanceof String s) {
      gen.writeStringProperty(name, s);
    } else {
      gen.writeName(name);
      context.writeValue(gen, value);
    }
  }

  /// A to-one relationship: the related model, or nothing when it is not loaded.
  public void relation(String name, @Nullable Object model) {
    if (model != null) {
      gen.writeName(name);
      model(model);
    }
  }

  /// A to-many relationship: an array of the related models (`[]` when loaded with none), or
  /// nothing when it is not loaded.
  public void relations(String name, @Nullable List<?> models) {
    if (models != null) {
      gen.writeName(name);
      gen.writeStartArray(models, models.size());
      for (Object model : models) {
        model(model);
      }
      gen.writeEndArray();
    }
  }

  /// A count, or nothing when it was not counted.
  public void count(String name, @Nullable Integer value) {
    if (value != null) {
      gen.writeNumberProperty(name, value.intValue());
    }
  }

  /// A related aggregate (`@Sum`, `@Avg`, `@Min`, `@Max`, `@Exists`), or nothing when not loaded.
  public void aggregate(String name, @Nullable Object value) {
    if (value != null) {
      gen.writeName(name);
      context.writeValue(gen, value);
    }
  }

  /// Writes one model as a JSON object.
  <T> void model(T model) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMetas.require(model.getClass());
    gen.writeStartObject(model);
    meta.writeJson(model, this);
    gen.writeEndObject();
  }
}
