package io.belac.larajava.inertia;

import org.jspecify.annotations.Nullable;

/// A prop's value, worked out only when the page sends the prop. It runs on the request's
/// virtual thread, so it may query the database or call another service.
@FunctionalInterface
public interface PropSupplier {

  @Nullable Object get() throws Exception;
}
