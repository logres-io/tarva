package io.belac.larajava.database.model;

/// Whether a [ModelQuery] excludes, includes, or filters to soft-deleted rows.
enum TrashedScope {
  WITHOUT,
  WITH,
  ONLY
}
