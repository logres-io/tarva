package io.belac.larajava.foundation;

import java.util.function.Consumer;

/// Lightweight transaction after-commit bridge bound via [ScopedValue]. `larajava-database` binds
/// [#HOOK] during outermost transactions so `larajava-core` services (such as events and queues)
/// defer post-commit side effects without depending on `larajava-database`.
public final class AfterCommit {

  public static final ScopedValue<Consumer<Runnable>> HOOK = ScopedValue.newInstance();

  private AfterCommit() {}

  /// Returns `true` when executing inside a database transaction that supports after-commit hooks.
  public static boolean isActive() {
    return HOOK.isBound();
  }

  /// Runs `action` immediately outside a transaction, or registers it to run after the outermost
  /// transaction commits (discarding it on rollback).
  public static void runOrDefer(Runnable action) {
    if (HOOK.isBound()) {
      HOOK.get().accept(action);
    } else {
      action.run();
    }
  }
}
