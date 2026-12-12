package io.belac.larajava.database.query;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostRow(long id, @Nullable Long userId, String title, int votes, @Nullable String body) {}
