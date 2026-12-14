package dev.seroni.ui.dashboard;

import dev.seroni.http.HealthProbe;
import dev.seroni.http.Request;
import dev.seroni.telemetry.MemorySpanExporter;
import dev.seroni.ui.UiAssets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Fluent builder for [SeroniDashboard] (Seroni's zero-JS-build Datastar operational UI for
/// health, routes, queues/failed jobs, and OpenTelemetry traces).
public final class SeroniDashboardBuilder {

  String prefix = "/_seroni";
  Predicate<Request> authorize = req -> false;
  UiAssets assets = UiAssets.bundled();
  final Map<String, HealthProbe> probes = new LinkedHashMap<>();
  @Nullable MemorySpanExporter traces;
  boolean plainCookies;

  SeroniDashboardBuilder() {}

  public SeroniDashboardBuilder prefix(String prefix) {
    String clean = prefix.startsWith("/") ? prefix : "/" + prefix;
    while (clean.endsWith("/") && clean.length() > 1) {
      clean = clean.substring(0, clean.length() - 1);
    }
    this.prefix = clean;
    return this;
  }

  /// Authorization gate evaluated on every dashboard request (returns `403 Forbidden` when false).
  public SeroniDashboardBuilder authorize(Predicate<Request> gate) {
    this.authorize = gate;
    return this;
  }

  public SeroniDashboardBuilder assets(UiAssets assets) {
    this.assets = assets;
    return this;
  }

  public SeroniDashboardBuilder probe(String name, HealthProbe probe) {
    this.probes.put(name, probe);
    return this;
  }

  public SeroniDashboardBuilder traces(MemorySpanExporter exporter) {
    this.traces = exporter;
    return this;
  }

  public SeroniDashboardBuilder plainHttpCookies() {
    this.plainCookies = true;
    return this;
  }

  public SeroniDashboard build() {
    return new SeroniDashboard(this);
  }
}
