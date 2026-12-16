package dev.tarva.validation;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Runs an input's rules over its data, field by field. Each field stops at its first failure;
/// a field that is absent or null skips every rule but the implicit ones (`required`,
/// `present`, …); a `Sometimes` field that is absent skips them all; a field that already
/// failed to bind skips them all.
final class Validator {

  private final InputData root;
  private final InputMeta<?> meta;
  private final ValidationErrors errors;
  private final RuleContext ctx;

  // The result of the last resolve.
  private @Nullable InputData found;
  private @Nullable InputField foundField;
  private boolean foundElement;

  Validator(InputData root, InputMeta<?> meta, ValidationErrors errors) {
    this(root, meta, errors, Map.of(), Map.of());
  }

  Validator(
      InputData root,
      InputMeta<?> meta,
      ValidationErrors errors,
      Map<String, String> customMessages,
      Map<String, String> customAttributes) {
    this.root = root;
    this.meta = meta;
    this.errors = errors;
    this.ctx = new RuleContext(root, errors, this, customMessages, customAttributes);
  }

  void run(Rules rules) {
    List<FieldRules> fields = rules.fields();
    for (int i = 0; i < fields.size(); i++) {
      field(root, meta, "", fields.get(i));
    }
  }

  /// Checks one field of the object `base`, whose keys start with `prefix`.
  private void field(InputData base, @Nullable InputMeta<?> baseMeta, String prefix, FieldRules f) {
    String key = Bind.key(prefix, f.name());
    if (errors.has(key)) {
      return;
    }
    resolve(base, baseMeta, f.name());
    InputData value = found;
    InputField field = foundField;
    boolean element = foundElement;
    if (value == null && field != null && !element && field.sometimes()) {
      return;
    }
    ctx.enter(key, value, field, element, null, -1);
    runAll(f.rules());
  }

  /// Runs rules on the current field until one fails or excludes the field.
  void runAll(List<Rule> rules) {
    for (int i = 0; i < rules.size(); i++) {
      if (rules.get(i) instanceof ExcludeRule ex && ex.shouldExclude(ctx)) {
        ctx.exclude();
        return;
      }
    }
    int before = ctx.failures();
    for (int i = 0; i < rules.size(); i++) {
      Rule rule = rules.get(i);
      InputData value = ctx.value();
      if (!rule.implicit() && (value == null || value.isNull())) {
        continue;
      }
      ctx.setActiveRule(rule instanceof NamedRule nr ? nr.name() : null);
      rule.validate(ctx);
      ctx.setActiveRule(null);
      if (ctx.isExcluded() || ctx.failures() != before) {
        return;
      }
    }
  }

  /// Runs rules on each item of the current list, keyed `list.0`, `list.1`, ….
  void each(List<Rule> rules) {
    String key = ctx.attribute();
    InputData list = ctx.value();
    InputField field = ctx.field();
    boolean element = ctx.element();
    InputData parent = ctx.parent();
    int index = ctx.index();
    int failures = ctx.failures();
    if (list == null || !list.isList()) {
      return;
    }
    boolean items = field != null && field.type() == FieldType.LIST && !element;
    for (int i = 0; i < list.size(); i++) {
      String itemKey = key + "." + i;
      if (!errors.has(itemKey)) {
        ctx.enter(itemKey, list.item(i), items ? field : null, items, list, i);
        runAll(rules);
      }
    }
    ctx.enter(key, list, field, element, parent, index);
    ctx.failures(failures);
  }

  /// Checks fields of each object in the current list, keyed `list.0.name`, ….
  void eachField(List<FieldRules> fields) {
    String key = ctx.attribute();
    InputData list = ctx.value();
    InputField field = ctx.field();
    boolean element = ctx.element();
    InputData parent = ctx.parent();
    int index = ctx.index();
    int failures = ctx.failures();
    if (list == null || !list.isList()) {
      return;
    }
    Class<?> input = field != null && !element ? field.input() : null;
    InputMeta<?> itemMeta = input == null ? null : InputMeta.of(input);
    for (int i = 0; i < list.size(); i++) {
      InputData item = list.item(i);
      if (item != null && item.isObject()) {
        String prefix = key + "." + i + ".";
        for (FieldRules f : fields) {
          field(item, itemMeta, prefix, f);
        }
      }
    }
    ctx.enter(key, list, field, element, parent, index);
    ctx.failures(failures);
  }

  /// The type of the field at a dotted path from the top.
  FieldType typeAt(String path) {
    resolve(root, meta, path);
    return RuleContext.typeOf(foundField, foundElement, found);
  }

  /// Finds the value and declared field at `path` below `base`, walking nested inputs and
  /// list items; sets [#found], [#foundField] and [#foundElement].
  private void resolve(InputData base, @Nullable InputMeta<?> baseMeta, String path) {
    InputData node = base;
    InputMeta<?> m = baseMeta;
    InputField f = null;
    boolean element = false;
    int start = 0;
    while (true) {
      int dot = path.indexOf('.', start);
      String segment = dot < 0
          ? (start == 0 ? path : path.substring(start))
          : path.substring(start, dot);
      node = node == null ? null : node.child(segment);
      if (f != null && f.type() == FieldType.LIST && !element) {
        element = true;
      } else {
        f = m == null ? null : m.field(segment);
        element = false;
      }
      Class<?> nested = f == null ? null : f.input();
      m = nested != null && (element || f.type() == FieldType.INPUT) ? InputMeta.of(nested) : null;
      if (dot < 0) {
        break;
      }
      start = dot + 1;
    }
    found = node;
    foundField = f;
    foundElement = element;
  }
}
