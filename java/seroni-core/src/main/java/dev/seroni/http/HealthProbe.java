package dev.seroni.http;

/// A single liveness/readiness probe run by [HealthCheck]. Throwing an exception marks the probe
/// unhealthy.
@FunctionalInterface
public interface HealthProbe {

  void check() throws Exception;
}
