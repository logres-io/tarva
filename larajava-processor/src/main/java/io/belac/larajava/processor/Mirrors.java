package io.belac.larajava.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.lang.model.AnnotatedConstruct;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;

/// Reads annotations by fully qualified name, without loading their classes.
final class Mirrors {

  private Mirrors() {}

  /// The annotation named `name` on `construct`, or null.
  static AnnotationMirror find(AnnotatedConstruct construct, String name) {
    for (AnnotationMirror m : construct.getAnnotationMirrors()) {
      TypeElement type = (TypeElement) m.getAnnotationType().asElement();
      if (type.getQualifiedName().contentEquals(name)) {
        return m;
      }
    }
    return null;
  }

  static boolean has(AnnotatedConstruct construct, String name) {
    return find(construct, name) != null;
  }

  /// The string member `member` of `mirror`, with its default applied.
  static String string(Elements elements, AnnotationMirror mirror, String member) {
    Map<? extends ExecutableElement, ? extends AnnotationValue> values =
        elements.getElementValuesWithDefaults(mirror);
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : values.entrySet()) {
      if (e.getKey().getSimpleName().contentEquals(member)) {
        return e.getValue().getValue() instanceof String s ? s : "";
      }
    }
    return "";
  }

  /// The boolean member `member` of `mirror`, with its default applied.
  static boolean bool(Elements elements, AnnotationMirror mirror, String member) {
    Map<? extends ExecutableElement, ? extends AnnotationValue> values =
        elements.getElementValuesWithDefaults(mirror);
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : values.entrySet()) {
      if (e.getKey().getSimpleName().contentEquals(member)) {
        return e.getValue().getValue() instanceof Boolean b && b;
      }
    }
    return false;
  }

  /// The `Class<?>` member `member` of `mirror` as a [TypeMirror], or null.
  static TypeMirror type(Elements elements, AnnotationMirror mirror, String member) {
    Map<? extends ExecutableElement, ? extends AnnotationValue> values =
        elements.getElementValuesWithDefaults(mirror);
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : values.entrySet()) {
      if (e.getKey().getSimpleName().contentEquals(member)) {
        return e.getValue().getValue() instanceof TypeMirror t ? t : null;
      }
    }
    return null;
  }

  /// The enum constant names of an enum-array member `member` of `mirror`.
  static List<String> enumNames(Elements elements, AnnotationMirror mirror, String member) {
    Map<? extends ExecutableElement, ? extends AnnotationValue> values =
        elements.getElementValuesWithDefaults(mirror);
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : values.entrySet()) {
      if (e.getKey().getSimpleName().contentEquals(member)
          && e.getValue().getValue() instanceof List<?> raw) {
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
          if (item instanceof AnnotationValue av
              && av.getValue() instanceof VariableElement ve) {
            out.add(ve.getSimpleName().toString());
          }
        }
        return out;
      }
    }
    return List.of();
  }
}
