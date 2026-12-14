package dev.seroni.database.migrations;

/// The work of a migration, usually calls to `Schema`.
@FunctionalInterface
public interface MigrationBody {
  void run() throws Exception;
}
