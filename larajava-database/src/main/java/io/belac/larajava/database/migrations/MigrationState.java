package io.belac.larajava.database.migrations;

/// Where a migration stands, as `migrate:status` prints it.
public enum MigrationState {
  RAN("ran"),
  PENDING("pending"),
  /// Not run yet, but sorts before a migration that has run.
  PENDING_OUT_OF_ORDER("pending, out of order"),
  /// Run, but no longer in the list.
  RAN_NOT_REGISTERED("ran, not registered");

  private final String label;

  MigrationState(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
