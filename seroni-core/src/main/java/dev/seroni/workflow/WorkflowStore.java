package dev.seroni.workflow;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Persistence store for durable [WorkflowInstance] snapshots.
public interface WorkflowStore {

  void save(WorkflowInstance instance);

  @Nullable WorkflowInstance find(String id);

  /// Returns all `WAITING` instances whose `wakeAt` is at or before `now`.
  List<WorkflowInstance> findDueTimers(Instant now);

  List<WorkflowInstance> listByStatus(WorkflowStatus status);
}
