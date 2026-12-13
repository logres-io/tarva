package io.belac.larajava.database;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/// Registry of named [Database] connections (`"default"` plus any additional named databases such
/// as `"analytics"` or `"reporting"`).
///
/// Configure via `DATABASE_URL` (default) and `DB_CONNECTIONS=analytics,reporting` with
/// `DB_ANALYTICS_URL`, `DB_REPORTING_URL`, etc., or programmatically via [#builder()].
public final class DatabaseManager implements AutoCloseable {

  public static final ServiceKey<DatabaseManager> KEY = ServiceKey.create("database.manager");
  public static final String DEFAULT_NAME = "default";

  private final String defaultName;
  private final Map<String, Database> connections;

  DatabaseManager(String defaultName, Map<String, Database> connections) {
    if (!connections.containsKey(defaultName)) {
      throw new IllegalArgumentException(
          "default database connection '" + defaultName + "' is not registered");
    }
    this.defaultName = defaultName;
    this.connections = Collections.unmodifiableMap(new LinkedHashMap<>(connections));
  }

  public static DatabaseManagerBuilder builder() {
    return new DatabaseManagerBuilder();
  }

  /// Boots the default connection (reusing `Database.KEY` if already registered) plus any named
  /// connections listed in `DB_CONNECTIONS`, and closes every connection owned by this manager on
  /// shutdown.
  public static DatabaseManager boot(BootContext ctx) {
    Config config = ctx.config();
    Database existingDefault = ctx.findService(Database.KEY);
    boolean ownsDefault = existingDefault == null;
    Database defaultDb = ownsDefault
        ? Database.open(DatabaseConfig.from(config), ctx.threads(), ctx.clock())
        : existingDefault;
    Map<String, Database> map = new LinkedHashMap<>();
    map.put(DEFAULT_NAME, defaultDb);

    String extra = config.string("db.connections", "");
    if (!extra.isBlank()) {
      for (String raw : extra.split(",")) {
        String name = raw.strip();
        if (name.isEmpty() || name.equals(DEFAULT_NAME)) {
          continue;
        }
        DatabaseConfig namedCfg = DatabaseConfig.forConnection(config, name);
        map.put(name, Database.open(namedCfg, ctx.threads(), ctx.clock()));
      }
    }

    DatabaseManager manager = new DatabaseManager(DEFAULT_NAME, map);
    ctx.onClose(() -> {
      for (Map.Entry<String, Database> entry : map.entrySet()) {
        if (entry.getKey().equals(DEFAULT_NAME) && !ownsDefault) {
          continue;
        }
        entry.getValue().close();
      }
    });
    return manager;
  }

  /// The default database connection.
  public Database connection() {
    return connections.get(defaultName);
  }

  /// The named database connection; throws [IllegalArgumentException] when unknown.
  public Database connection(String name) {
    Database db = connections.get(name);
    if (db == null) {
      throw new IllegalArgumentException(
          "Unknown database connection '" + name + "'. Configured: " + connections.keySet());
    }
    return db;
  }

  public boolean has(String name) {
    return connections.containsKey(name);
  }

  public Set<String> names() {
    return connections.keySet();
  }

  public String defaultName() {
    return defaultName;
  }

  @Override
  public void close() {
    for (Database db : connections.values()) {
      db.close();
    }
  }
}
