package dev.seroni.database.migrations;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.schema.Schema;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Dumps the current database schema DDL into a `.sql` file (`schema:dump`).
@Command(name = "schema:dump", description = "Dump the database schema to a SQL file.")
final class SchemaDumpCommand implements Callable<Integer> {

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--database", description = "Named database connection to dump.")
  @Nullable String database;

  @Option(names = "--path", description = "Destination SQL file path.")
  @Nullable Path path;

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      Database db =
          database != null && !database.isBlank() ? DB.connection(database) : DB.connection();
      String sql = Schema.on(db).dumpSql();
      Path target =
          path != null
              ? path
              : Path.of(
                  "database/schema/"
                      + db.dialect().name().toLowerCase(Locale.ROOT)
                      + "-schema.sql");
      if (target.getParent() != null) {
        Files.createDirectories(target.getParent());
      }
      Files.writeString(target, sql, StandardCharsets.UTF_8);
      out.println("Schema dumped to " + target);
      out.flush();
      return 0;
    } catch (Exception e) {
      err.println("Schema dump failed: " + e.getMessage());
      err.flush();
      return 1;
    }
  }
}
