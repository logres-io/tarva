package dev.tarva.http;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/// Default in-process [MaintenanceStore] backed by an [AtomicReference].
public final class MemoryMaintenanceStore implements MaintenanceStore {

  private final AtomicReference<MaintenanceState.@Nullable Payload> state;

  public MemoryMaintenanceStore() {
    this(null);
  }

  public MemoryMaintenanceStore(MaintenanceState.@Nullable Payload initial) {
    this.state = new AtomicReference<>(initial);
  }

  @Override
  public void put(MaintenanceState.Payload payload) {
    state.set(Objects.requireNonNull(payload, "payload"));
  }

  @Override
  public Optional<MaintenanceState.Payload> get() {
    return Optional.ofNullable(state.get());
  }

  @Override
  public void delete() {
    state.set(null);
  }

  @Override
  public boolean isDown() {
    return state.get() != null;
  }
}
