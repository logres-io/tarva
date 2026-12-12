package io.belac.larajava.processor;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/// Checks shared by the processors.
final class TypeChecks {

  private TypeChecks() {}

  /// Whether a record has a component whose type (or a type argument of it) does not resolve
  /// yet: it may be generated in this round, so the record waits for the next.
  static boolean hasUnresolvedTypes(TypeElement type) {
    if (type.getKind() != ElementKind.RECORD) {
      return false;
    }
    for (RecordComponentElement c : type.getRecordComponents()) {
      if (isUnresolved(c.asType())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isUnresolved(TypeMirror type) {
    if (type.getKind() == TypeKind.ERROR) {
      return true;
    }
    if (type instanceof DeclaredType declared) {
      for (TypeMirror arg : declared.getTypeArguments()) {
        if (isUnresolved(arg)) {
          return true;
        }
      }
    }
    return false;
  }
}
