package io.belac.larajava.database.seeding;

/// A [Seeder] wrapping a lambda with an explicit name for `db:seed --class=<name>`.
final class NamedSeeder implements Seeder {

  private final String name;
  private final Seeder body;

  NamedSeeder(String name, Seeder body) {
    this.name = name;
    this.body = body;
  }

  @Override
  public void run() throws Exception {
    body.run();
  }

  @Override
  public String name() {
    return name;
  }
}
