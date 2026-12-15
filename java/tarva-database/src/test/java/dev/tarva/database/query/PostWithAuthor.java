package dev.tarva.database.query;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record PostWithAuthor(String title, @Nullable String name) {}
