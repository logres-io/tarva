package io.belac.larajava.database.schema;

enum AlterKind {
  RENAME_COLUMN,
  DROP_COLUMN,
  DROP_INDEX,
  DROP_UNIQUE,
  DROP_FOREIGN
}
