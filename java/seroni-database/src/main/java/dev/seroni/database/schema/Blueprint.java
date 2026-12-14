package dev.seroni.database.schema;

import dev.seroni.database.Identifiers;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Describes one table, for `Schema.create` and `Schema.alter`:
///
/// ```java
/// Schema.create("posts", table -> {
///   table.id();
///   table.foreignId("user_id").constrained().cascadeOnDelete();
///   table.string("title");
///   table.text("body").nullable();
///   table.timestamps();
///   table.index("user_id", "created_at");
/// });
/// ```
///
/// Each column method returns a [ColumnDefinition] for modifiers. Columns are `NOT NULL` unless
/// made `nullable()`. Names must match `[A-Za-z_][A-Za-z0-9_]*`. In `alter`, new columns are
/// added first, then renames and drops in the order called, then new indexes, then new foreign
/// keys.
///
/// SQLite stores `decimal` as `numeric`, so its decimals are approximate (they read back as
/// doubles).
public final class Blueprint {

  private final String table;
  private final List<ColumnDefinition> columns = new ArrayList<>();
  private final List<IndexDefinition> indexes = new ArrayList<>();
  private final List<ForeignKeyDefinition> foreignKeys = new ArrayList<>();
  private final List<Alteration> alterations = new ArrayList<>();
  private final List<CheckConstraint> checks = new ArrayList<>();

  Blueprint(String table) {
    this.table = Identifiers.check(table);
  }

  // ---- Columns ---------------------------------------------------------------------------

  /// An auto-incrementing big integer primary key named `id`.
  public ColumnDefinition id() {
    return bigIncrements("id");
  }

  /// An auto-incrementing integer primary key.
  public ColumnDefinition increments(String name) {
    return column(name, ColumnKind.INCREMENTS);
  }

  /// An auto-incrementing big integer primary key.
  public ColumnDefinition bigIncrements(String name) {
    return column(name, ColumnKind.BIG_INCREMENTS);
  }

  public ColumnDefinition integer(String name) {
    return column(name, ColumnKind.INTEGER);
  }

  public ColumnDefinition bigInteger(String name) {
    return column(name, ColumnKind.BIG_INTEGER);
  }

  /// An optimistic-locking version column named `version` (`BIGINT NOT NULL DEFAULT 1`).
  public ColumnDefinition version() {
    return version("version");
  }

  /// An optimistic-locking version column with a custom name (`BIGINT NOT NULL DEFAULT 1`).
  public ColumnDefinition version(String name) {
    return bigInteger(name).defaultValue(1);
  }

  public ColumnDefinition smallInteger(String name) {
    return column(name, ColumnKind.SMALL_INTEGER);
  }

  public ColumnDefinition tinyInteger(String name) {
    return column(name, ColumnKind.TINY_INTEGER);
  }

  public ColumnDefinition floatColumn(String name) {
    return column(name, ColumnKind.FLOAT);
  }

  public ColumnDefinition doubleColumn(String name) {
    return column(name, ColumnKind.DOUBLE);
  }

  /// An exact number with `total` digits, `places` of them after the point.
  public ColumnDefinition decimal(String name, int total, int places) {
    if (total < 1 || places < 0 || places > total) {
      throw new IllegalArgumentException(
          "decimal needs 1 <= total and 0 <= places <= total, not (" + total + ", " + places + ")");
    }
    return column(name, ColumnKind.DECIMAL).withSize(total, places);
  }

  public ColumnDefinition bool(String name) {
    return column(name, ColumnKind.BOOLEAN);
  }

  /// A `varchar(255)`; [ColumnDefinition#length(int)] changes the size.
  public ColumnDefinition string(String name) {
    return column(name, ColumnKind.STRING);
  }

  /// A `char(255)`; [ColumnDefinition#length(int)] changes the size.
  public ColumnDefinition charColumn(String name) {
    return column(name, ColumnKind.CHAR);
  }

  public ColumnDefinition text(String name) {
    return column(name, ColumnKind.TEXT);
  }

  public ColumnDefinition mediumText(String name) {
    return column(name, ColumnKind.MEDIUM_TEXT);
  }

  public ColumnDefinition longText(String name) {
    return column(name, ColumnKind.LONG_TEXT);
  }

  /// A vector embedding column (`vector(dimensions)` on PostgreSQL/pgvector, `json`/`text` elsewhere).
  public ColumnDefinition vector(String name, int dimensions) {
    if (dimensions < 1) {
      throw new IllegalArgumentException("vector dimensions must be >= 1, not " + dimensions);
    }
    return column(name, ColumnKind.VECTOR).withDimensions(dimensions);
  }

  /// Adds `<name>_type` (`varchar(255)`) and `<name>_id` (`bigint`) polymorphic columns plus a
  /// composite index.
  public void morphs(String name) {
    String typeCol = Identifiers.check(name + "_type");
    String idCol = Identifiers.check(name + "_id");
    string(typeCol);
    bigInteger(idCol);
    index(typeCol, idCol);
  }

  /// Nullable variant of [#morphs(String)].
  public void nullableMorphs(String name) {
    String typeCol = Identifiers.check(name + "_type");
    String idCol = Identifiers.check(name + "_id");
    string(typeCol).nullable();
    bigInteger(idCol).nullable();
    index(typeCol, idCol);
  }

  /// Adds a table-level `CHECK (<expression>)` constraint.
  public void check(String expression) {
    checks.add(new CheckConstraint(null, expression));
  }

  /// Adds a named table-level `CONSTRAINT <name> CHECK (<expression>)` constraint.
  public void check(String name, String expression) {
    checks.add(new CheckConstraint(Identifiers.check(name), expression));
  }

  /// Adds a full-text index across `columns` (GIN `to_tsvector` on PostgreSQL, `FULLTEXT` on MySQL).
  public IndexDefinition fullText(String... columns) {
    if (columns.length == 0) {
      throw new IllegalArgumentException("fullText index requires at least one column");
    }
    List<String> checked = new ArrayList<>(columns.length);
    for (String c : columns) {
      checked.add(Identifiers.check(c));
    }
    IndexDefinition def = new IndexDefinition(IndexKind.FULLTEXT, checked);
    indexes.add(def);
    return def;
  }

  List<CheckConstraint> checks() {
    return checks;
  }

  /// One of `values`: a native `enum` on MySQL and MariaDB, text with a check elsewhere.
  public ColumnDefinition enumeration(String name, String... values) {
    if (values.length == 0) {
      throw new IllegalArgumentException("enumeration " + name + " needs at least one value");
    }
    return column(name, ColumnKind.ENUM).withValues(List.of(values));
  }

  public ColumnDefinition json(String name) {
    return column(name, ColumnKind.JSON);
  }

  /// `jsonb` on PostgreSQL, `json` on MySQL and MariaDB, text on SQLite.
  public ColumnDefinition jsonb(String name) {
    return column(name, ColumnKind.JSONB);
  }

  public ColumnDefinition date(String name) {
    return column(name, ColumnKind.DATE);
  }

  public ColumnDefinition time(String name) {
    return column(name, ColumnKind.TIME);
  }

  public ColumnDefinition dateTime(String name) {
    return column(name, ColumnKind.DATE_TIME);
  }

  /// `timestamp` on PostgreSQL, `datetime` elsewhere. Stored in UTC, with no time zone.
  public ColumnDefinition timestamp(String name) {
    return column(name, ColumnKind.TIMESTAMP);
  }

  /// Nullable `created_at` and `updated_at` timestamps.
  public void timestamps() {
    timestamp("created_at").nullable();
    timestamp("updated_at").nullable();
  }

  /// A nullable `deleted_at` timestamp.
  public ColumnDefinition softDeletes() {
    return timestamp("deleted_at").nullable();
  }

  public ColumnDefinition binary(String name) {
    return column(name, ColumnKind.BINARY);
  }

  public ColumnDefinition uuid(String name) {
    return column(name, ColumnKind.UUID);
  }

  public ColumnDefinition ulid(String name) {
    return column(name, ColumnKind.ULID);
  }

  /// An unsigned big integer (a plain big integer where there is no unsigned), for a key that
  /// points at another table's `id`. Chain `constrained()` to add the foreign key.
  public ColumnDefinition foreignId(String name) {
    return column(name, ColumnKind.FOREIGN_ID);
  }

  /// A nullable `remember_token` of 100 characters.
  public ColumnDefinition rememberToken() {
    return string("remember_token").length(100).nullable();
  }

  // ---- Indexes and keys ------------------------------------------------------------------

  /// A primary key over `columns`.
  public IndexDefinition primary(String... columns) {
    return index(IndexKind.PRIMARY, columns);
  }

  /// A unique index over `columns`, named `{table}_{columns}_unique`.
  public IndexDefinition unique(String... columns) {
    return index(IndexKind.UNIQUE, columns);
  }

  /// An index over `columns`, named `{table}_{columns}_index`.
  public IndexDefinition index(String... columns) {
    return index(IndexKind.INDEX, columns);
  }

  /// A foreign key on existing `columns`; follow it with `references(table, column)`.
  public ForeignKeyDefinition foreign(String... columns) {
    for (String c : columns) {
      plain(c);
    }
    ForeignKeyDefinition fk = new ForeignKeyDefinition(List.of(columns));
    foreignKeys.add(fk);
    return fk;
  }

  // ---- Changes, for alter ----------------------------------------------------------------

  public void renameColumn(String from, String to) {
    alterations.add(new Alteration(AlterKind.RENAME_COLUMN, plain(from), plain(to)));
  }

  public void dropColumn(String... names) {
    for (String name : names) {
      alterations.add(new Alteration(AlterKind.DROP_COLUMN, plain(name), null));
    }
  }

  /// Drops an index by name, such as `posts_user_id_index`.
  public void dropIndex(String name) {
    alterations.add(new Alteration(AlterKind.DROP_INDEX, plain(name), null));
  }

  /// Drops a unique index by name, such as `users_email_unique`.
  public void dropUnique(String name) {
    alterations.add(new Alteration(AlterKind.DROP_UNIQUE, plain(name), null));
  }

  /// Drops a foreign key by name, such as `posts_user_id_foreign`. Not supported on SQLite.
  public void dropForeign(String name) {
    alterations.add(new Alteration(AlterKind.DROP_FOREIGN, plain(name), null));
  }

  /// Drops `created_at` and `updated_at`.
  public void dropTimestamps() {
    dropColumn("created_at", "updated_at");
  }

  /// Drops `deleted_at`.
  public void dropSoftDeletes() {
    dropColumn("deleted_at");
  }

  // ---- For the grammar -------------------------------------------------------------------

  String table() {
    return table;
  }

  List<ColumnDefinition> columns() {
    return columns;
  }

  List<Alteration> alterations() {
    return alterations;
  }

  /// Every index, from the column modifiers first and then the table-level calls. At most one
  /// of them is a primary key, and none when a column already numbers itself.
  List<IndexDefinition> indexes() {
    List<IndexDefinition> all = new ArrayList<>();
    boolean keyed = false;
    for (ColumnDefinition c : columns) {
      keyed |= c.kind().autoIncrement();
      if (c.isPrimary()) {
        all.add(new IndexDefinition(IndexKind.PRIMARY, List.of(c.name())));
      }
      if (c.isUnique()) {
        all.add(new IndexDefinition(IndexKind.UNIQUE, List.of(c.name())));
      }
      if (c.isIndexed()) {
        all.add(new IndexDefinition(IndexKind.INDEX, List.of(c.name())));
      }
    }
    all.addAll(indexes);
    long primaries = all.stream().filter(i -> i.kind() == IndexKind.PRIMARY).count();
    if (primaries > (keyed ? 0 : 1)) {
      throw new IllegalStateException("table " + table + " has more than one primary key");
    }
    return all;
  }

  /// Every foreign key, from the column modifiers first and then `foreign(...)`.
  List<ForeignKeyDefinition> foreignKeys() {
    List<ForeignKeyDefinition> all = new ArrayList<>();
    for (ColumnDefinition c : columns) {
      @Nullable ForeignKeyDefinition fk = c.foreignKey();
      if (fk != null) {
        all.add(fk);
      }
    }
    all.addAll(foreignKeys);
    return all;
  }

  private ColumnDefinition column(String name, ColumnKind kind) {
    plain(name);
    for (ColumnDefinition existing : columns) {
      if (existing.name().equals(name)) {
        throw new IllegalArgumentException("column " + name + " is added twice to " + table);
      }
    }
    ColumnDefinition column = new ColumnDefinition(name, kind);
    columns.add(column);
    return column;
  }

  private IndexDefinition index(IndexKind kind, String[] columns) {
    for (String c : columns) {
      plain(c);
    }
    IndexDefinition index = new IndexDefinition(kind, List.of(columns));
    indexes.add(index);
    return index;
  }

  /// A column, index or constraint name: a valid identifier with no table part.
  private static String plain(String name) {
    if (Identifiers.check(name).indexOf('.') >= 0) {
      throw new IllegalArgumentException("'" + name + "' must be a plain name, without a dot");
    }
    return name;
  }
}
