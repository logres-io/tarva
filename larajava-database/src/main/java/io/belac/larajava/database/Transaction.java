package io.belac.larajava.database;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// An open transaction: its session, its savepoint depth, and the hooks to run after commit.
/// Bound in a `ScopedValue` and used only by the thread that began it.
final class Transaction {

  private static final Logger LOG = LoggerFactory.getLogger(Transaction.class);

  private final SqlSession session;
  private final Thread owner;
  private int depth;
  private @Nullable List<Runnable> hooks;

  Transaction(SqlSession session, Thread owner) {
    this.session = session;
    this.owner = owner;
  }

  SqlSession session() {
    return session;
  }

  Thread owner() {
    return owner;
  }

  /// Opens a savepoint for a nested transaction and returns its name.
  String pushSavepoint() {
    String name = "larajava_sp" + (++depth);
    session.savepoint(name);
    return name;
  }

  void popSavepoint() {
    depth--;
  }

  int hookCount() {
    List<Runnable> h = hooks;
    return h == null ? 0 : h.size();
  }

  void addHook(Runnable hook) {
    List<Runnable> h = hooks;
    if (h == null) {
      h = new ArrayList<>(4);
      hooks = h;
    }
    h.add(hook);
  }

  /// Forgets hooks added by a nested transaction that rolled back.
  void dropHooksFrom(int count) {
    List<Runnable> h = hooks;
    if (h != null && h.size() > count) {
      h.subList(count, h.size()).clear();
    }
  }

  /// Runs the hooks in order. A failing hook is logged; the commit stands.
  void runAfterCommit() {
    List<Runnable> h = hooks;
    if (h == null) {
      return;
    }
    for (Runnable hook : h) {
      try {
        hook.run();
      } catch (RuntimeException e) {
        LOG.atError().setMessage("an after-commit hook failed").setCause(e).log();
      }
    }
  }
}
