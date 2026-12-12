package io.belac.larajava.validation;

import java.lang.reflect.Field;

/// Finds the generated `<Name>_` class of an input, once per class. Reading its `META` field is
/// the one reflective step of validation.
final class InputMetas extends ClassValue<InputMeta<?>> {

  static final InputMetas LOOKUP = new InputMetas();

  private InputMetas() {}

  @Override
  protected InputMeta<?> computeValue(Class<?> type) {
    String name = type.getName() + "_";
    Object meta;
    try {
      Class<?> generated = Class.forName(name, true, type.getClassLoader());
      Field field = generated.getField("META");
      meta = field.get(null);
    } catch (ClassNotFoundException | NoSuchFieldException e) {
      throw new IllegalStateException(
          "no input metadata for " + type.getName() + ": " + name + " was not generated. "
              + "Annotate the record with @Input and put larajava-processor on the annotation "
              + "processor path (Gradle: annotationProcessor(project(\":larajava-processor\")))",
          e);
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(
          "cannot read " + name + ".META: make the input public or open its package", e);
    }
    if (!(meta instanceof InputMeta<?> m) || m.type() != type) {
      throw new IllegalStateException(name + ".META is not the input metadata of " + type.getName());
    }
    return m;
  }
}
