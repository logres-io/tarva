package io.belac.larajava.foundation;

import io.belac.larajava.ValueBased;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// The scope of one thread, captured so a task on another thread runs with the same application,
/// services and request.
///
/// Scoped values reach other threads only through `StructuredTaskScope`, which is still a preview
/// API, so tasks re-bind them from this snapshot instead.
@ValueBased
public record ScopeSnapshot(@Nullable Application app, @Nullable RequestScope request) {

  public static ScopeSnapshot capture(boolean withRequest) {
    Application a = Current.APP.isBound() ? Current.APP.get() : null;
    RequestScope r = withRequest && Current.REQUEST.isBound() ? Current.REQUEST.get() : null;
    return new ScopeSnapshot(a, r);
  }

  public <T> T call(Callable<T> task) throws Exception {
    Application a = app;
    if (a == null) {
      return task.call();
    }
    ScopedValue.Carrier carrier = a.carrier();
    if (request != null) {
      carrier = carrier.where(Current.REQUEST, request);
    }
    return carrier.call(task::call);
  }
}
