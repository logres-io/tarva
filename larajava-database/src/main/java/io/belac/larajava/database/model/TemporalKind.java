package io.belac.larajava.database.model;

/// Relative time comparisons evaluated against the application's injected clock in UTC.
public enum TemporalKind {
  PAST,
  FUTURE,
  TODAY,
  BEFORE_TODAY,
  AFTER_TODAY
}
