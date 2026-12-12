package io.belac.larajava.database.migrations;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.database.schema.SchemaManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Runs a list of migrations against a database and records them in the `migrations` table
/// (`id`, `migration`, `batch`), which is created on first use.
///
/// Migration bodies use `Schema` and `DB`, which act on the bound database, so give the
/// migrator that same database.
public final class Migrator {

  private static final Logger LOG = LoggerFactory.getLogger(Migrator.class);
  private static final String TABLE = "migrations";

  private final Database db;
  private final SchemaManager schema;
  private final List<Migration> migrations;

  public Migrator(Database db, List<Migration> migrations) {
    this.db = db;
    this.schema = Schema.on(db);
    this.migrations = List.copyOf(migrations);
  }

  /// Runs the pending migrations in name order as one batch and returns their names. Each runs
  /// with its `migrations` row in one transaction. The first failure stops the run and is
  /// rethrown; migrations that already ran stay applied. Duplicate names throw
  /// [IllegalStateException] before anything runs.
  public List<String> migrate() throws Exception {
    List<Migration> sorted = sorted();
    ensureTable();
    Map<String, Integer> ran = ran();
    List<Migration> pending = sorted.stream().filter(m -> !ran.containsKey(m.name())).toList();
    if (pending.isEmpty()) {
      return List.of();
    }
    int batch = ran.values().stream().max(Integer::compare).orElse(0) + 1;
    List<String> done = new ArrayList<>();
    for (Migration m : pending) {
      run(m, batch);
      done.add(m.name());
    }
    return done;
  }

  /// Drops every table, then runs all migrations as one batch. Duplicate names are refused
  /// before anything is dropped.
  public List<String> fresh() throws Exception {
    sorted();
    schema.dropAllTables();
    LOG.atInfo().setMessage("dropped all tables").log();
    return migrate();
  }

  /// Every registered and every recorded migration, in name order.
  public List<MigrationStatus> status() {
    List<Migration> sorted = sorted();
    Map<String, Integer> ran = schema.hasTable(TABLE) ? ran() : Map.of();
    @Nullable String latest = ran.keySet().stream().max(Comparator.naturalOrder()).orElse(null);
    TreeMap<String, MigrationStatus> rows = new TreeMap<>();
    Set<String> registered = new HashSet<>();
    for (Migration m : sorted) {
      registered.add(m.name());
      Integer batch = ran.get(m.name());
      MigrationState state = batch != null ? MigrationState.RAN
          : latest != null && m.name().compareTo(latest) < 0
              ? MigrationState.PENDING_OUT_OF_ORDER : MigrationState.PENDING;
      rows.put(m.name(), new MigrationStatus(m.name(), batch, state));
    }
    ran.forEach((name, batch) -> {
      if (!registered.contains(name)) {
        rows.put(name, new MigrationStatus(name, batch, MigrationState.RAN_NOT_REGISTERED));
      }
    });
    return List.copyOf(rows.values());
  }

  private void run(Migration m, int batch) throws Exception {
    LOG.atInfo().setMessage("migrating").addKeyValue("migration", m.name()).log();
    try {
      if (m.transactional()) {
        db.transaction(() -> apply(m, batch));
      } else {
        apply(m, batch);
      }
    } catch (Exception e) {
      LOG.atError()
          .setMessage("migration failed")
          .addKeyValue("migration", m.name())
          .setCause(e)
          .log();
      throw e;
    }
    LOG.atInfo()
        .setMessage("migrated")
        .addKeyValue("migration", m.name())
        .addKeyValue("batch", batch)
        .log();
  }

  private void apply(Migration m, int batch) throws Exception {
    m.body().run();
    db.exec("insert into migrations (migration, batch) values (?, ?)", m.name(), batch);
  }

  private List<Migration> sorted() {
    List<Migration> sorted = new ArrayList<>(migrations);
    sorted.sort(Comparator.comparing(Migration::name));
    for (int i = 1; i < sorted.size(); i++) {
      if (sorted.get(i).name().equals(sorted.get(i - 1).name())) {
        throw new IllegalStateException("two migrations are named " + sorted.get(i).name());
      }
    }
    return sorted;
  }

  private void ensureTable() {
    if (!schema.hasTable(TABLE)) {
      schema.create(TABLE, table -> {
        table.id();
        table.string("migration").unique();
        table.integer("batch");
      });
    }
  }

  private Map<String, Integer> ran() {
    Map<String, Integer> ran = new HashMap<>();
    db.selectEach(row -> ran.put(row.string("migration"), row.intValue("batch")),
        "select migration, batch from migrations");
    return ran;
  }
}
