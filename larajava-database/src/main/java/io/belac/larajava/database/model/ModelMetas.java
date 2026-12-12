package io.belac.larajava.database.model;

import java.lang.reflect.Field;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/// Finds the generated `<Name>_` class of a model, once per class. Reading its `META` field is
/// the one reflective step of the models layer.
///
/// A class with no model metadata is remembered as such, so asking again costs no exception.
final class ModelMetas extends ClassValue<Optional<ModelMeta<?>>> {

  static final ModelMetas LOOKUP = new ModelMetas();

  private ModelMetas() {}

  /// The metadata of `type`, or null when it has none.
  static @Nullable ModelMeta<?> find(Class<?> type) {
    return LOOKUP.get(type).orElse(null);
  }

  /// The metadata of `type`; [IllegalStateException] when it has none.
  static ModelMeta<?> require(Class<?> type) {
    Optional<ModelMeta<?>> meta = LOOKUP.get(type);
    if (meta.isEmpty()) {
      throw missing(type, type.getName() + "_");
    }
    return meta.get();
  }

  @Override
  protected Optional<ModelMeta<?>> computeValue(Class<?> type) {
    String name = type.getName() + "_";
    Object meta;
    try {
      Class<?> generated = Class.forName(name, true, type.getClassLoader());
      Field field = generated.getField("META");
      meta = field.get(null);
    } catch (ClassNotFoundException | NoSuchFieldException e) {
      return Optional.empty();
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(
          "cannot read " + name + ".META: make the model public or open its package", e);
    }
    if (meta instanceof ModelMeta<?> m && m.type() == type) {
      return Optional.of(m);
    }
    return Optional.empty();
  }

  private static IllegalStateException missing(Class<?> type, String name) {
    return new IllegalStateException(
        "no model metadata for " + type.getName() + ": " + name + " was not generated. "
            + "Annotate the record with @Model and put larajava-processor on the annotation "
            + "processor path (Gradle: annotationProcessor(project(\":larajava-processor\")))");
  }
}
