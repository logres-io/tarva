package dev.tarva.session;

import dev.tarva.ValueBased;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// One session held in [MemorySessionStore].
@ValueBased
record MemorySessionEntry(String payload, Instant lastActivity, @Nullable String userId) {}
