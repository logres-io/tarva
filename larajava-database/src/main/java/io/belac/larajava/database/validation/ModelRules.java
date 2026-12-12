package io.belac.larajava.database.validation;

import io.belac.larajava.database.model.ModelMeta;

/// `unique` and `exists` against a model's table, using its metadata.
///
/// ```java
/// field(StorePost_.SLUG, ModelRules.unique(Post.class).ignore(post)),
/// field(StorePost_.USER_ID, ModelRules.exists(User.class))
/// ```
public final class ModelRules {

  private ModelRules() {}

  /// No row of the model's table has the field's value in the column named like the field
  /// (`email` for the `email` field). [UniqueRule#ignore] takes a model or its key.
  public static UniqueRule unique(Class<?> model) {
    ModelMeta<?> meta = ModelMeta.of(model);
    return new UniqueRule(Lookup.of(meta.table(), null, meta.keyColumn()));
  }

  /// No row of the model's table has the field's value in `column`.
  public static UniqueRule unique(Class<?> model, String column) {
    ModelMeta<?> meta = ModelMeta.of(model);
    return new UniqueRule(Lookup.of(meta.table(), column, meta.keyColumn()));
  }

  /// A row of the model's table has the field's value as its key.
  public static ExistsRule exists(Class<?> model) {
    ModelMeta<?> meta = ModelMeta.of(model);
    return new ExistsRule(Lookup.of(meta.table(), meta.keyColumn(), meta.keyColumn()));
  }

  /// A row of the model's table has the field's value in `column`.
  public static ExistsRule exists(Class<?> model, String column) {
    ModelMeta<?> meta = ModelMeta.of(model);
    return new ExistsRule(Lookup.of(meta.table(), column, meta.keyColumn()));
  }
}
