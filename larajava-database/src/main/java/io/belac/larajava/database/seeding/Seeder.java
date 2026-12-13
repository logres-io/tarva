package io.belac.larajava.database.seeding;

/// A database seeder executed by `db:seed`, `migrate --seed`, or `Seeder.call(...)`.
@FunctionalInterface
public interface Seeder {

  /// Populates database rows using `Models`, `DB`, or `Factory`.
  void run() throws Exception;

  /// Display/lookup name for `--class=<name>`. Defaults to the class simple name.
  default String name() {
    return getClass().getSimpleName();
  }

  /// Creates a named [Seeder] from a lambda.
  static Seeder of(String name, Seeder body) {
    return new NamedSeeder(name, body);
  }

  /// Runs each child seeder in order.
  static void call(Seeder... seeders) throws Exception {
    for (Seeder seeder : seeders) {
      seeder.run();
    }
  }
}
