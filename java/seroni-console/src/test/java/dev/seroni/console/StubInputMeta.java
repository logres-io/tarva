package dev.seroni.console;

import dev.seroni.validation.FieldType;
import dev.seroni.validation.InputData;
import dev.seroni.validation.InputField;
import dev.seroni.validation.InputMeta;
import dev.seroni.validation.ValidationErrors;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class StubInputMeta implements InputMeta<Object> {

  private final List<InputField> fields = List.of(
      InputField.of("title", FieldType.STRING),
      InputField.of("views", FieldType.INTEGER).asNullable());

  @Override
  public Class<Object> type() {
    return Object.class;
  }

  @Override
  public List<InputField> fields() {
    return fields;
  }

  @Override
  public @Nullable InputField field(String name) {
    for (InputField f : fields) {
      if (f.name().equals(name)) {
        return f;
      }
    }
    return null;
  }

  @Override
  public Object bind(InputData data, String prefix, ValidationErrors errors) {
    return new Object();
  }
}
