package dev.seroni.database.query;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostRow(long id, @Nullable Long userId, String title, int votes, @Nullable String body) {}
