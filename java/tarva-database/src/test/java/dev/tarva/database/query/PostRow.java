package dev.tarva.database.query;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostRow(long id, @Nullable Long userId, String title, int votes, @Nullable String body) {}
