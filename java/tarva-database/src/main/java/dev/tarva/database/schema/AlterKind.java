package dev.tarva.database.schema;

enum AlterKind {
  RENAME_COLUMN,
  DROP_COLUMN,
  DROP_INDEX,
  DROP_UNIQUE,
  DROP_FOREIGN
}
