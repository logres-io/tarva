package io.belac.larajava.database.query;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostWithAuthor(String title, @Nullable String name) {}
