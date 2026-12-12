package io.belac.larajava.database.migrations;

import io.belac.larajava.foundation.Current;
import java.io.PrintWriter;

/// The check that keeps `migrate` and `migrate:fresh` from running in production by accident.
final class ProductionGuard {

  private ProductionGuard() {}

  /// Whether to refuse: the environment is `production` (also when `APP_ENV` is unset) and
  /// `--force` was not given. Says why on `err`.
  static boolean refuses(boolean force, String command, PrintWriter err) {
    if (force || !"production".equalsIgnoreCase(Current.app().environment())) {
      return false;
    }
    err.println("Refusing to run " + command + " in production. Use --force to run it anyway.");
    err.flush();
    return true;
  }
}
