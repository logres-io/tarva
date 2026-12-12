package io.belac.larajava.schedule;

import java.time.LocalTime;

/// Package-private [ScopedValue] holding the evaluated local time during `between` / `unlessBetween`
/// filter checks so they use the injected `InstantSource` rather than wall-clock time.
final class ScheduleEvalTime {

  static final ScopedValue<LocalTime> CURRENT = ScopedValue.newInstance();

  private ScheduleEvalTime() {}
}
