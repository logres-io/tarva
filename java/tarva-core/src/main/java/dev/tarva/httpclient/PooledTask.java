package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import dev.tarva.http.Method;

/// A single queued outbound request scheduled by [HttpPool].
@ValueBased
record PooledTask(String key, PendingRequest request, Method method, String url) {}
