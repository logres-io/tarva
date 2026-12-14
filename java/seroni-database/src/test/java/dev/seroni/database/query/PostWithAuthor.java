package dev.seroni.database.query;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostWithAuthor(String title, @Nullable String name) {}
