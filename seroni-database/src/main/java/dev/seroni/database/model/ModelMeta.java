package dev.seroni.database.model;

import dev.seroni.database.Row;
import dev.seroni.database.RowMapper;
import dev.seroni.database.Values;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// What the framework knows about a model record, written as plain source by
/// `seroni-processor` into `<Name>_` (`Post` → `Post_`, whose `META` field is the instance).
///
/// Columns are addressed by column name (`user_id`; the generated constants such as
/// `Post_.USER_ID` hold them). Relationships and counts are addressed by component name
/// (`user`, `commentsCount`).
///
/// It is also the model's [RowMapper]: [#bind(Row)] finds each column's position in a result
/// once, and the bound mapper (the generated `<Name>_Rows`) reads every row by position.
public interface ModelMeta<T> extends RowMapper<T> {

  /// The metadata generated for `type`, found once per class. Throws [IllegalStateException]
  /// when there is none (the record is not a `@Model`, or the processor did not run).
  static <T> ModelMeta<T> of(Class<T> type) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMetas.require(type);
    return meta;
  }

  /// The model's record class.
  Class<T> type();

  /// The table name.
  String table();

  /// Every column, in component order.
  List<String> columns();

  /// Whether `column` is one of [#columns()].
  boolean hasColumn(String column);

  /// The primary key's column (the column of the `id` component).
  String keyColumn();

  /// Whether the key is a database-assigned `long` or a generated `UUID`.
  KeyType keyType();

  /// The columns marked [DbDefault], in component order.
  List<String> dbDefaultColumns();

  /// The column of a `createdAt` component, or null when the model has none.
  @Nullable String createdAtColumn();

  /// The column of an `updatedAt` component, or null when the model has none.
  @Nullable String updatedAtColumn();

  /// The soft-delete timestamp column for `@SoftDeletes` models, or null when hard-deleted.
  default @Nullable String softDeleteColumn() {
    return null;
  }

  /// The optimistic-locking version column for `@Version` models, or null when unversioned.
  default @Nullable String versionColumn() {
    return null;
  }

  /// Whether `column` accepts `NULL` (its component is `@Nullable`). Throws
  /// [IllegalArgumentException] for an unknown column.
  boolean isNullable(String column);

  /// The columns a create must be given: every column that is not nullable, the key, a
  /// `createdAt`/`updatedAt` timestamp or a [DbDefault] column, in component order.
  List<String> requiredColumns();

  /// Builds a model from the current row. Every column must be in the row; relationships and
  /// counts are `null`. Finds the columns by name on each call: to map many rows, [#bind(Row)]
  /// once and map with the result.
  @Override
  T map(Row row);

  /// A mapper for every row of the result `first` belongs to: each column's position is found
  /// here, once, and each row is then read by position. Throws [IllegalStateException] naming
  /// the model when the result lacks a column.
  @Override
  RowMapper<T> bind(Row first);

  /// Builds a model from column values, through the canonical constructor: every value is
  /// converted as [#with] converts it, a missing nullable column is `null`, a missing `long`
  /// key is `0` (not saved), and relationships and counts are `null`. Other columns in
  /// `values` are ignored. Throws [IllegalArgumentException] for a missing or `null` value of
  /// a column that is not nullable, or a value of the wrong type.
  T fromValues(Values values);

  /// The key of `model`: a boxed `long` (`0` when not saved) or a `UUID` (null when not saved).
  @Nullable Object key(T model);

  /// The value of a column of `model`. Throws [IllegalArgumentException] for an unknown column.
  @Nullable Object value(T model, String column);

  /// The value of any component of `model`: a column by column name, or a relationship or a
  /// count by component name (null when not loaded). Throws [IllegalArgumentException] for
  /// an unknown name.
  @Nullable Object get(T model, String component);

  /// Every column of `model` with its value, in component order.
  Values values(T model);

  /// A copy of `model` with one component replaced. `component` is the column name for a
  /// column (`user_id`), and the component name for a relationship (`user`) or a count
  /// (`commentsCount`). Numbers are converted to the component's type (an `Integer` fits a
  /// `long`); `null` is refused for a component that is not `@Nullable`. Throws
  /// [IllegalArgumentException] for an unknown name or a value of the wrong type.
  T with(T model, String component, @Nullable Object value);

  /// Every relationship, in component order.
  List<Relation> relations();

  /// The relationship with this component name, or null.
  @Nullable Relation relation(String name);

  /// Every [Count] component, in component order.
  List<RelationCount> counts();

  /// Every related aggregate component (`@Sum`, `@Avg`, `@Min`, `@Max`, `@Exists`), in order.
  default List<RelationAggregate> aggregates() {
    return List.of();
  }

  /// Writes the properties of `model` as Laravel writes a model: every column under its column
  /// name in component order (`null` included), then each loaded relationship and each filled
  /// count under the snake_case of its component name (`comments`, `comments_count`). The
  /// caller writes the braces around them.
  void writeJson(T model, ModelJsonWriter out);

  /// The [Count] component counting `relation`, or null when there is none.
  default @Nullable String countComponent(String relation) {
    for (RelationCount count : counts()) {
      if (count.relation().equals(relation)) {
        return count.component();
      }
    }
    return null;
  }

  /// The aggregate component matching `(relation, column, kind)`, or null when there is none.
  default @Nullable String aggregateComponent(String relation, String column, AggregateKind kind) {
    for (RelationAggregate agg : aggregates()) {
      if (agg.relation().equals(relation)
          && agg.column().equals(column)
          && agg.kind() == kind) {
        return agg.component();
      }
    }
    return null;
  }

  /// Whether any column transforms values on write (for example `Encrypted<T>` or `PasswordHash`).
  default boolean hasCustomWrite() {
    return false;
  }

  /// Encodes a column value for SQL writes (encrypting `Encrypted<T>` or extracting `PasswordHash`).
  default @Nullable Object encodeColumn(String column, @Nullable Object value) {
    return value;
  }

  /// Whether `column` on `model` was decrypted using a previous key and must be re-encrypted on write.
  default boolean needsReencrypt(T model, String column) {
    return false;
  }
}
