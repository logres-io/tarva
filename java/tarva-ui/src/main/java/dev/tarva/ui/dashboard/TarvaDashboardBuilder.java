package dev.tarva.ui.dashboard;

import dev.tarva.http.HealthProbe;
import dev.tarva.http.Request;
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.ui.UiAssets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Fluent builder for [TarvaDashboard] (Tarva's zero-JS-build Datastar operational UI for
/// health, routes, queues/failed jobs, and OpenTelemetry traces).
public final class TarvaDashboardBuilder {

  String prefix = "/_tarva";
  Predicate<Request> authorize = req -> false;
  UiAssets assets = UiAssets.bundled();
  final Map<String, HealthProbe> probes = new LinkedHashMap<>();
  @Nullable MemorySpanExporter traces;
  boolean plainCookies;

  TarvaDashboardBuilder() {}

  public TarvaDashboardBuilder prefix(String prefix) {
    String clean = prefix.startsWith("/") ? prefix : "/" + prefix;
    while (clean.endsWith("/") && clean.length() > 1) {
      clean = clean.substring(0, clean.length() - 1);
    }
    this.prefix = clean;
    return this;
  }

  /// Authorization gate evaluated on every dashboard request (returns `403 Forbidden` when false).
  public TarvaDashboardBuilder authorize(Predicate<Request> gate) {
    this.authorize = gate;
    return this;
  }

  public TarvaDashboardBuilder assets(UiAssets assets) {
    this.assets = assets;
    return this;
  }

  public TarvaDashboardBuilder probe(String name, HealthProbe probe) {
    this.probes.put(name, probe);
    return this;
  }

  public TarvaDashboardBuilder traces(MemorySpanExporter exporter) {
    this.traces = exporter;
    return this;
  }

  public TarvaDashboardBuilder plainHttpCookies() {
    this.plainCookies = true;
    return this;
  }

  public TarvaDashboard build() {
    return new TarvaDashboard(this);
  }
}
