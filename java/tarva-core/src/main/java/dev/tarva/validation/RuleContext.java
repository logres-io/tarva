package dev.tarva.validation;

import dev.tarva.foundation.Current;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// What a [Rule] sees: the field being checked, its value and type, the whole input, and the
/// way to report a failure. One context serves a whole validation; it moves from field to
/// field (and item to item inside [Rule#each]), so a rule must not keep it.
///
/// A rule that is not [Rule#implicit()] only ever sees a present, non-null value.
public final class RuleContext {

  private final InputData input;
  private final ValidationErrors errors;
  private final Validator validator;
  private final Map<String, String> customMessages;
  private final Map<String, String> customAttributes;

  private String key = "";
  private @Nullable String activeRule;
  private @Nullable InputData value;
  private FieldType type = FieldType.STRING;
  private @Nullable InputField field;
  private boolean element;
  private @Nullable InputData parent;
  private int index = -1;
  private @Nullable String label;
  private int failures;
  private boolean excluded;

  RuleContext(
      InputData input,
      ValidationErrors errors,
      Validator validator,
      Map<String, String> customMessages,
      Map<String, String> customAttributes) {
    this.input = input;
    this.errors = errors;
    this.validator = validator;
    this.customMessages = customMessages;
    this.customAttributes = customAttributes;
  }

  /// The field's key, used for its messages: `title`, `author.name`, `tags.1`.
  public String attribute() {
    return key;
  }

  /// The field as messages show it: `first name`, `author.name`.
  public String label() {
    String l = label;
    if (l == null) {
      String custom = customAttributes.get(key);
      l = custom != null ? custom : Messages.label(key);
      label = l;
    }
    return l;
  }

  /// The value, or null when the field is absent.
  public @Nullable InputData value() {
    return value;
  }

  /// Whether the field was sent (possibly as null).
  public boolean present() {
    return value != null;
  }

  /// The value's text when it is a string, number or boolean; otherwise null.
  public @Nullable String text() {
    InputData v = value;
    return v == null ? null : v.text();
  }

  /// What the field holds: declared by its component, or read from the value when the field
  /// is not one of the input's components.
  public FieldType type() {
    return type;
  }

  /// The whole input.
  public InputData input() {
    return input;
  }

  /// Another value of the input by its dotted path from the top (`password_confirmation`,
  /// `author.name`), or null when absent.
  public @Nullable InputData lookup(String path) {
    return input.at(path);
  }

  /// The size Laravel compares: the number for a numeric field, the item count of a list or
  /// object, otherwise the number of characters.
  public double size() {
    return size(value, type);
  }

  /// The current time, from the application's clock.
  public Instant now() {
    return Current.app().clock().instant();
  }

  /// Reports a failure of this field. `:attribute` in the message becomes [#label()]; the
  /// field's remaining rules are skipped.
  public void fail(String message) {
    String resolved = message;
    if (!customMessages.isEmpty()) {
      String specific = activeRule != null ? customMessages.get(key + "." + activeRule) : null;
      if (specific != null) {
        resolved = specific;
      } else {
        String byField = customMessages.get(key);
        if (byField != null) {
          resolved = byField;
        }
      }
    }
    errors.add(key, resolved.replace(":attribute", label()));
    failures++;
  }

  void setActiveRule(@Nullable String ruleName) {
    this.activeRule = ruleName;
  }

  // ---- For the built-in rules -------------------------------------------------------------

  /// The type of another field, by its dotted path from the top.
  FieldType typeOf(String path) {
    return validator.typeAt(path);
  }

  /// The list the value is an item of, inside [Rule#each]; otherwise null.
  @Nullable InputData parent() {
    return parent;
  }

  /// The value's position in [#parent()], or -1.
  int index() {
    return index;
  }

  void each(List<Rule> rules) {
    validator.each(rules);
  }

  void eachField(List<FieldRules> fields) {
    validator.eachField(fields);
  }

  void runAll(List<Rule> rules) {
    validator.runAll(rules);
  }

  // ---- For the validator ------------------------------------------------------------------

  void enter(
      String key, @Nullable InputData value, @Nullable InputField field, boolean element,
      @Nullable InputData parent, int index) {
    this.key = key;
    this.value = value;
    this.field = field;
    this.element = element;
    this.parent = parent;
    this.index = index;
    this.label = null;
    this.excluded = false;
    this.type = typeOf(field, element, value);
  }

  void exclude() {
    this.excluded = true;
  }

  boolean isExcluded() {
    return excluded;
  }

  @Nullable InputField field() {
    return field;
  }

  boolean element() {
    return element;
  }

  int failures() {
    return failures;
  }

  void failures(int n) {
    failures = n;
  }

  ValidationErrors errors() {
    return errors;
  }

  /// The declared type of a field (or of an item of its list), else the value's own kind.
  static FieldType typeOf(@Nullable InputField field, boolean element, @Nullable InputData value) {
    if (field != null) {
      FieldType item = field.elementType();
      return element && item != null ? item : field.type();
    }
    if (value == null) {
      return FieldType.STRING;
    }
    if (value.isList()) {
      return FieldType.LIST;
    }
    if (value.isObject()) {
      return FieldType.INPUT;
    }
    if (value.isNumber()) {
      return FieldType.NUMBER;
    }
    return value.isBoolean() ? FieldType.BOOLEAN : FieldType.STRING;
  }

  static double size(@Nullable InputData v, FieldType type) {
    if (v == null || v.isNull()) {
      return 0;
    }
    if (v.isList() || v.isObject()) {
      return v.size();
    }
    String t = v.text();
    if (t == null) {
      return 0;
    }
    if (type.numeric() && Numbers.isNumeric(t)) {
      return Double.parseDouble(t);
    }
    return t.codePointCount(0, t.length());
  }
}
