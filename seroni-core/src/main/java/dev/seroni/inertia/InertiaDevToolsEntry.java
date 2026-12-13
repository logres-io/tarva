package dev.seroni.inertia;

import dev.seroni.ValueBased;
import java.time.Instant;
import java.util.List;

/// One recorded Inertia request snapshot captured by [InertiaDevTools].
@ValueBased
public record InertiaDevToolsEntry(
    Instant timestamp,
    String method,
    String url,
    String component,
    int status,
    long durationMicros,
    boolean partialReload,
    List<String> propKeys) {

  public InertiaDevToolsEntry {
    propKeys = List.copyOf(propKeys);
  }
}
