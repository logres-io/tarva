package dev.seroni.workflow;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory [WorkflowStore] used by default.
public final class MemoryWorkflowStore implements WorkflowStore {

  private final ConcurrentHashMap<String, WorkflowInstance> store = new ConcurrentHashMap<>();

  @Override
  public void save(WorkflowInstance instance) {
    store.put(instance.id(), instance);
  }

  @Override
  public @Nullable WorkflowInstance find(String id) {
    return store.get(id);
  }

  @Override
  public List<WorkflowInstance> findDueTimers(Instant now) {
    List<WorkflowInstance> due = new ArrayList<>();
    for (WorkflowInstance inst : store.values()) {
      if (inst.status() == WorkflowStatus.WAITING
          && inst.wakeAt() != null
          && !inst.wakeAt().isAfter(now)) {
        due.add(inst);
      }
    }
    return List.copyOf(due);
  }

  @Override
  public List<WorkflowInstance> listByStatus(WorkflowStatus status) {
    List<WorkflowInstance> out = new ArrayList<>();
    for (WorkflowInstance inst : store.values()) {
      if (inst.status() == status) {
        out.add(inst);
      }
    }
    return List.copyOf(out);
  }
}
