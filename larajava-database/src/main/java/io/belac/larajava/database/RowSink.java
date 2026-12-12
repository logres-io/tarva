package io.belac.larajava.database;

/// Receives the rows of a query one by one; returns false to stop reading.
@FunctionalInterface
interface RowSink {
  boolean accept(Row row);
}
