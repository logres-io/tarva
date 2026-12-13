package dev.seroni.http;

import java.util.LinkedHashMap;
import java.util.Map;

/// Health endpoint handler matching Laravel's `/up` route with pluggable dependency probes (e.g.
/// database, Redis, storage). Returns `200 OK` when every probe passes, or `503 Service
/// Unavailable` with per-probe status when any fails.
public final class HealthCheck implements Handler {

  private final Map<String, HealthProbe> probes = new LinkedHashMap<>();

  public static HealthCheck create() {
    return new HealthCheck();
  }

  public HealthCheck probe(String name, HealthProbe probe) {
    probes.put(name, probe);
    return this;
  }

  @Override
  public Response handle(Request request) {
    Map<String, String> results = new LinkedHashMap<>();
    boolean healthy = true;
    for (Map.Entry<String, HealthProbe> entry : probes.entrySet()) {
      try {
        entry.getValue().check();
        results.put(entry.getKey(), "ok");
      } catch (Exception e) {
        healthy = false;
        results.put(entry.getKey(), "failed");
      }
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("status", healthy ? "ok" : "degraded");
    if (!results.isEmpty()) {
      body.put("checks", results);
    }
    return Response.json(healthy ? 200 : 503, body).withHeader("Cache-Control", "no-store");
  }
}
