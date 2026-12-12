package io.belac.larajava.processor;

import java.util.List;
import javax.lang.model.element.TypeElement;

/// A checked input record: everything [InputWriter] needs to write its `<Name>_` class.
final class InputSpec {

  final TypeElement type;
  final String packageName;
  final String simpleName;
  /// Every component, in declaration order.
  final List<InputFieldSpec> fields;
  /// Whether this is a `@QueryInput` (lenient query filter) rather than a `@Input`.
  final boolean queryInput;
  /// Target `@Model` when `@Input(fills = Model.class)` is set, else null.
  final TypeElement fillsModel;

  InputSpec(
      TypeElement type,
      String packageName,
      List<InputFieldSpec> fields,
      boolean queryInput,
      TypeElement fillsModel) {
    this.type = type;
    this.packageName = packageName;
    this.simpleName = type.getSimpleName().toString();
    this.fields = List.copyOf(fields);
    this.queryInput = queryInput;
    this.fillsModel = fillsModel;
  }

  boolean hasTransforms() {
    for (InputFieldSpec f : fields) {
      if (!f.transforms.isEmpty()) {
        return true;
      }
    }
    return false;
  }
}
