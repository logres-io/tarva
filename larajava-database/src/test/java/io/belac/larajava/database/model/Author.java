package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A model with a two-word relationship and count, for the JSON tests (it has no table).
@ValueBased
@Model
public record Author(
    long id,
    String penName,
    @HasMany @Nullable List<BlogPost> blogPosts,
    @Count("blogPosts") @Nullable Integer blogPostsCount) {}
