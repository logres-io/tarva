package io.belac.larajava.foundation;

import java.util.function.Consumer;

/// Typed exception reporter registered via [ExceptionConfiguration#reportable].
final class ExceptionReporter {

  final Class<? extends Throwable> type;
  final Consumer<Throwable> callback;

  ExceptionReporter(Class<? extends Throwable> type, Consumer<Throwable> callback) {
    this.type = type;
    this.callback = callback;
  }
}
