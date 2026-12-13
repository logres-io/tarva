package dev.seroni.database.model;

/// Whether a [ModelQuery] excludes, includes, or filters to soft-deleted rows.
enum TrashedScope {
  WITHOUT,
  WITH,
  ONLY
}
