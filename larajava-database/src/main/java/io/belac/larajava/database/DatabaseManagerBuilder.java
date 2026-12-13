package io.belac.larajava.database;

import java.util.LinkedHashMap;
import java.util.Map;

/// Programmatic builder for [DatabaseManager].
public final class DatabaseManagerBuilder {

  private String defaultName = DatabaseManager.DEFAULT_NAME;
  private final Map<String, Database> connections = new LinkedHashMap<>();

  DatabaseManagerBuilder() {}

  public DatabaseManagerBuilder defaultConnection(Database db) {
    connections.put(DatabaseManager.DEFAULT_NAME, db);
    return this;
  }

  public DatabaseManagerBuilder defaultName(String name) {
    this.defaultName = name;
    return this;
  }

  public DatabaseManagerBuilder connection(String name, Database db) {
    if (name.isBlank()) {
      throw new IllegalArgumentException("database connection name must not be blank");
    }
    connections.put(name, db);
    return this;
  }

  public DatabaseManager build() {
    return new DatabaseManager(defaultName, connections);
  }
}
