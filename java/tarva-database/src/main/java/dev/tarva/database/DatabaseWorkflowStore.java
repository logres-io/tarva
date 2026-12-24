package dev.tarva.database;

import dev.tarva.database.schema.Schema;
import dev.tarva.database.schema.SchemaManager;
import dev.tarva.json.Json;
import dev.tarva.workflow.WorkflowInstance;
import dev.tarva.workflow.WorkflowStatus;
import dev.tarva.workflow.WorkflowStore;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// SQL-backed [WorkflowStore] persisting durable workflow state across restarts in a `workflows`
/// table across SQLite, PostgreSQL, and MySQL.
public final class DatabaseWorkflowStore implements WorkflowStore {

  private final Database db;
  private final String table;

  public DatabaseWorkflowStore(Database db) {
    this(db, "workflows");
  }

  public DatabaseWorkflowStore(Database db, String table) {
    this.db = db;
    this.table = table;
  }

  /// Creates the table if it is missing, and adds the columns that an older one lacks. Stop servers
  /// with an older Tarva before they share an upgraded table: they save without checking `version`.
  public DatabaseWorkflowStore ensureTable() {
    char q = db.dialect().identifierQuote();
    // MySQL's TEXT holds 64 KB, which the results of a few steps can exceed.
    boolean mysql = db.dialect() == Dialect.MYSQL || db.dialect() == Dialect.MARIADB;
    String text = mysql ? "LONGTEXT" : "TEXT";
    db.unprepared(
        "CREATE TABLE IF NOT EXISTS "
            + q
            + table
            + q
            + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY, "
            + "name VARCHAR(255) NOT NULL, "
            + "status VARCHAR(32) NOT NULL, "
            + "input_json " + text + " NOT NULL, "
            + "output_json " + text + " NULL, "
            + "error " + text + " NULL, "
            + "wake_at VARCHAR(64) NULL, "
            + "waiting_for_signal VARCHAR(255) NULL, "
            + "completed_steps " + text + " NOT NULL, "
            + "signals " + text + " NOT NULL, "
            + "created_at VARCHAR(64) NOT NULL, "
            + "updated_at VARCHAR(64) NOT NULL, "
            + "version BIGINT NOT NULL DEFAULT 1, "
            + "runner VARCHAR(64) NULL, "
            + "lease_until_ms BIGINT NULL"
            + ")");
    addColumnIfMissing("version", "BIGINT NOT NULL DEFAULT 1");
    addColumnIfMissing("runner", "VARCHAR(64) NULL");
    addColumnIfMissing("lease_until_ms", "BIGINT NULL");
    return this;
  }

  private void addColumnIfMissing(String column, String type) {
    SchemaManager schema = Schema.on(db);
    if (schema.hasColumn(table, column)) {
      return;
    }
    char q = db.dialect().identifierQuote();
    try {
      db.unprepared("ALTER TABLE " + q + table + q + " ADD COLUMN " + column + " " + type);
    } catch (QueryException e) {
      // Another server that started at the same time may have added it.
      if (!schema.hasColumn(table, column)) {
        throw e;
      }
    }
  }

  @Override
  public boolean save(WorkflowInstance inst) {
    Instant leaseUntil = inst.leaseUntil();
    Values vals =
        Values.of(
            "name", inst.name(),
            "status", inst.status().name(),
            "input_json", inst.inputJson(),
            "output_json", inst.outputJson(),
            "error", inst.error(),
            "wake_at", inst.wakeAt() != null ? inst.wakeAt().toString() : null,
            "waiting_for_signal", inst.waitingForSignal(),
            "completed_steps", Json.string(inst.completedSteps()),
            "signals", Json.string(inst.signals()),
            "updated_at", inst.updatedAt().toString(),
            "version", inst.version(),
            "runner", inst.runner(),
            "lease_until_ms", leaseUntil != null ? leaseUntil.toEpochMilli() : null);
    if (inst.version() == 1) {
      return db.table(table)
              .insertOrIgnore(
                  vals.with("id", inst.id()).with("created_at", inst.createdAt().toString()))
          == 1;
    }
    return db.table(table)
            .where("id", "=", inst.id())
            .where("version", "=", inst.version() - 1)
            .update(vals)
        == 1;
  }

  @Override
  public @Nullable WorkflowInstance find(String id) {
    List<WorkflowInstance> found =
        mapRows(db.table(table).where("id", "=", id).limit(1).get(Row.class));
    return found.isEmpty() ? null : found.getFirst();
  }

  @Override
  public List<WorkflowInstance> findDueTimers(Instant now) {
    return mapRows(
        db.table(table)
            .where("status", "=", WorkflowStatus.WAITING.name())
            .whereNotNull("wake_at")
            .where("wake_at", "<=", now.toString())
            .get(Row.class));
  }

  @Override
  public List<WorkflowInstance> findAbandoned(Instant now) {
    return mapRows(
        db.table(table)
            .whereNotNull("runner")
            .where("lease_until_ms", "<=", now.toEpochMilli())
            .get(Row.class));
  }

  @Override
  public List<WorkflowInstance> listByStatus(WorkflowStatus status) {
    return mapRows(db.table(table).where("status", "=", status.name()).get(Row.class));
  }

  private static List<WorkflowInstance> mapRows(List<Row> rows) {
    List<WorkflowInstance> out = new ArrayList<>(rows.size());
    for (Row r : rows) {
      out.add(mapRow(r));
    }
    return List.copyOf(out);
  }

  @SuppressWarnings("unchecked")
  private static WorkflowInstance mapRow(Row row) {
    String wakeAtStr = row.stringOrNull("wake_at");
    Long leaseUntilMs = row.longOrNull("lease_until_ms");
    Map<String, String> steps =
        Json.read(row.string("completed_steps").getBytes(StandardCharsets.UTF_8), Map.class);
    Map<String, String> signals =
        Json.read(row.string("signals").getBytes(StandardCharsets.UTF_8), Map.class);
    return new WorkflowInstance(
        row.string("id"),
        row.string("name"),
        WorkflowStatus.valueOf(row.string("status")),
        row.string("input_json"),
        row.stringOrNull("output_json"),
        row.stringOrNull("error"),
        wakeAtStr != null ? Instant.parse(wakeAtStr) : null,
        row.stringOrNull("waiting_for_signal"),
        steps,
        signals,
        Instant.parse(row.string("created_at")),
        Instant.parse(row.string("updated_at")),
        row.longValue("version"),
        row.stringOrNull("runner"),
        leaseUntilMs != null ? Instant.ofEpochMilli(leaseUntilMs) : null);
  }
}
