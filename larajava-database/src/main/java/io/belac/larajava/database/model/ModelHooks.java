package io.belac.larajava.database.model;

import io.belac.larajava.database.Values;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/// Per-[io.belac.larajava.database.Database] registry of [ModelObserver] lifecycle hooks.
///
/// Lookup is a single map check (`isEmpty()` fast path) so models with no observers allocate
/// nothing on the hot path.
public final class ModelHooks {

  private final ConcurrentHashMap<Class<?>, CopyOnWriteArrayList<ModelObserver<?>>> observers =
      new ConcurrentHashMap<>();

  public ModelHooks() {}

  /// Registers `observer` for lifecycle events of `type`.
  public <T> void observe(Class<T> type, ModelObserver<T> observer) {
    observers.computeIfAbsent(type, ignored -> new CopyOnWriteArrayList<>()).add(observer);
  }

  /// Removes all observers registered for `type`.
  public void clear(Class<?> type) {
    observers.remove(type);
  }

  /// Removes all registered observers for every model type.
  public void clearAll() {
    observers.clear();
  }

  /// Whether any observer is registered for `type`.
  public boolean hasObservers(Class<?> type) {
    if (observers.isEmpty()) {
      return false;
    }
    List<ModelObserver<?>> list = observers.get(type);
    return list != null && !list.isEmpty();
  }

  @SuppressWarnings("unchecked")
  private <T> @Nullable List<ModelObserver<T>> list(Class<T> type) {
    if (observers.isEmpty()) {
      return null;
    }
    List<?> raw = observers.get(type);
    if (raw == null || raw.isEmpty()) {
      return null;
    }
    return (List<ModelObserver<T>>) (List<?>) raw;
  }

  /// Runs `creating` then `saving(null, ...)` observers for `type`.
  <T> Values beforeCreate(Class<T> type, Values values) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return values;
    }
    Values out = values;
    for (ModelObserver<T> observer : list) {
      out = observer.creating(out);
    }
    for (ModelObserver<T> observer : list) {
      out = observer.saving(null, out);
    }
    return out;
  }

  /// Runs `created` then `saved` observers for `type`.
  <T> void afterCreate(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.created(model);
    }
    for (ModelObserver<T> observer : list) {
      observer.saved(model);
    }
  }

  /// Runs `updating` then `saving(existing, ...)` observers for `type`.
  <T> Values beforeUpdate(Class<T> type, T existing, Values changes) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return changes;
    }
    Values out = changes;
    for (ModelObserver<T> observer : list) {
      out = observer.updating(existing, out);
    }
    for (ModelObserver<T> observer : list) {
      out = observer.saving(existing, out);
    }
    return out;
  }

  /// Runs `updated` then `saved` observers for `type`.
  <T> void afterUpdate(Class<T> type, T previous, T current) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.updated(previous, current);
    }
    for (ModelObserver<T> observer : list) {
      observer.saved(current);
    }
  }

  <T> void beforeDelete(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.deleting(model);
    }
  }

  <T> void afterDelete(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.deleted(model);
    }
  }

  <T> void beforeForceDelete(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.forceDeleting(model);
    }
  }

  <T> void afterForceDelete(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.forceDeleted(model);
    }
  }

  <T> void beforeRestore(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.restoring(model);
    }
  }

  <T> void afterRestore(Class<T> type, T model) {
    List<ModelObserver<T>> list = list(type);
    if (list == null) {
      return;
    }
    for (ModelObserver<T> observer : list) {
      observer.restored(model);
    }
  }
}
