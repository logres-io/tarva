package io.belac.larajava.database.seeding;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Explicit registry of application seeders (no classpath scanning), registered with
/// `DatabaseCommands.register(console, migrations, seeders)`.
public final class DatabaseSeeders {

  private final @Nullable Seeder defaultSeeder;
  private final Map<String, Seeder> byName;

  private DatabaseSeeders(@Nullable Seeder defaultSeeder, Map<String, Seeder> byName) {
    this.defaultSeeder = defaultSeeder;
    this.byName = Map.copyOf(byName);
  }

  /// A registry with one default seeder (also addressable by its name).
  public static DatabaseSeeders of(Seeder defaultSeeder, Seeder... extra) {
    Map<String, Seeder> map = new LinkedHashMap<>();
    map.put(defaultSeeder.name(), defaultSeeder);
    for (Seeder s : extra) {
      map.put(s.name(), s);
    }
    return new DatabaseSeeders(defaultSeeder, map);
  }

  public @Nullable Seeder defaultSeeder() {
    return defaultSeeder;
  }

  public @Nullable Seeder find(String name) {
    return byName.get(name);
  }

  public Set<String> names() {
    return byName.keySet();
  }
}
