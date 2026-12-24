package dev.tarva.workflow;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Persistence store for durable [WorkflowInstance] snapshots.
public interface WorkflowStore {

  /// Saves `instance` if the stored version is the one just before `instance.version()`, or if
  /// nothing is stored and that is `1`. Answers `false`, and changes nothing, if another server
  /// saved first. The comparison and the write must be one atomic operation.
  boolean save(WorkflowInstance instance);

  @Nullable WorkflowInstance find(String id);

  /// Returns all `WAITING` instances whose `wakeAt` is at or before `now`.
  List<WorkflowInstance> findDueTimers(Instant now);

  /// Returns all instances with a `runner` whose `leaseUntil` is at or before `now`: the server that
  /// ran them stopped before it finished.
  List<WorkflowInstance> findAbandoned(Instant now);

  List<WorkflowInstance> listByStatus(WorkflowStatus status);
}
