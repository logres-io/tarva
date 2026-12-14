package dev.seroni.database;

import dev.seroni.json.Json;
import dev.seroni.workflow.WorkflowInstance;
import dev.seroni.workflow.WorkflowStatus;
import dev.seroni.workflow.WorkflowStore;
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

  public DatabaseWorkflowStore ensureTable() {
    char q = db.dialect().identifierQuote();
    db.unprepared(
        "CREATE TABLE IF NOT EXISTS "
            + q
            + table
            + q
            + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY, "
            + "name VARCHAR(255) NOT NULL, "
            + "status VARCHAR(32) NOT NULL, "
            + "input_json TEXT NOT NULL, "
            + "output_json TEXT NULL, "
            + "error TEXT NULL, "
            + "wake_at VARCHAR(64) NULL, "
            + "waiting_for_signal VARCHAR(255) NULL, "
            + "completed_steps TEXT NOT NULL, "
            + "signals TEXT NOT NULL, "
            + "created_at VARCHAR(64) NOT NULL, "
            + "updated_at VARCHAR(64) NOT NULL"
            + ")");
    return this;
  }

  @Override
  public void save(WorkflowInstance inst) {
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
            "updated_at", inst.updatedAt().toString());
    long updated = db.table(table).where("id", "=", inst.id()).update(vals);
    if (updated == 0) {
      db.table(table)
          .insert(
              vals.with("id", inst.id()).with("created_at", inst.createdAt().toString()));
    }
  }

  @Override
  public @Nullable WorkflowInstance find(String id) {
    Row row = db.table(table).where("id", "=", id).first(Row.class);
    return row == null ? null : mapRow(row);
  }

  @Override
  public List<WorkflowInstance> findDueTimers(Instant now) {
    List<Row> rows =
        db.table(table)
            .where("status", "=", WorkflowStatus.WAITING.name())
            .whereNotNull("wake_at")
            .where("wake_at", "<=", now.toString())
            .get(Row.class);
    List<WorkflowInstance> out = new ArrayList<>(rows.size());
    for (Row r : rows) {
      out.add(mapRow(r));
    }
    return List.copyOf(out);
  }

  @Override
  public List<WorkflowInstance> listByStatus(WorkflowStatus status) {
    List<Row> rows = db.table(table).where("status", "=", status.name()).get(Row.class);
    List<WorkflowInstance> out = new ArrayList<>(rows.size());
    for (Row r : rows) {
      out.add(mapRow(r));
    }
    return List.copyOf(out);
  }

  @SuppressWarnings("unchecked")
  private static WorkflowInstance mapRow(Row row) {
    String wakeAtStr = row.stringOrNull("wake_at");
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
        Instant.parse(row.string("updated_at")));
  }
}
