package io.belac.larajava.inertia;

import io.belac.larajava.ValueBased;

/// Broadcast subscription metadata emitted under `liveProps` so the client automatically reloads
/// the prop when an event arrives on the given broadcast channel.
@ValueBased
public record LivePropConfig(String channel, String event) {}
