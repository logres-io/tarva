package io.belac.larajava.database;

import java.sql.PreparedStatement;

/// One entry in a [ConnectionStatements] cache: a prepared statement, whether a call is using it
/// right now, and the schema epoch when it was prepared. Kept as a mutable holder so borrowing
/// and returning allocate nothing.
final class StatementSlot {

  final String sql;
  final PreparedStatement statement;
  final long epoch;
  boolean inUse;

  StatementSlot(String sql, PreparedStatement statement, long epoch, boolean inUse) {
    this.sql = sql;
    this.statement = statement;
    this.epoch = epoch;
    this.inUse = inUse;
  }
}
