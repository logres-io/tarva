package dev.seroni.database;

import dev.seroni.ValueBased;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@ValueBased
record Post(long id, String title, int votes, @Nullable String body, Instant createdAt) {}
