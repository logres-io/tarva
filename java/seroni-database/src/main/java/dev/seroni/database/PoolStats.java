package dev.seroni.database;

import dev.seroni.ValueBased;

/// Live snapshot of [ConnectionPool] state and lifetime counters, suitable for Prometheus gauges,
/// health checks, and dashboards.
@ValueBased
public record PoolStats(
    int max,
    int open,
    int active,
    int idle,
    int waiting,
    long totalBorrows,
    long totalTimeouts,
    long totalCreated,
    long totalRetired,
    long totalLeaks) {}
