package dev.seroni.json;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// A plain record with two-word components, for the snake_case tests.
@ValueBased
public record ArticleBody(long authorId, String fullTitle, @Nullable String subTitle) {}
