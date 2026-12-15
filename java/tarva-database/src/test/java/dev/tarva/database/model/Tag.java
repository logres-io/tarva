package dev.tarva.database.model;

import dev.tarva.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A tag, the other side of [Post#tags()] through the default `post_tag` pivot.
@ValueBased
@Model
public record Tag(long id, String name, @BelongsToMany @Nullable List<Post> posts) {}
