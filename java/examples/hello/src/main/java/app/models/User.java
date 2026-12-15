package app.models;

import dev.tarva.database.model.HasMany;
import dev.tarva.database.model.Model;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A person who writes posts and comments.
@Model
public record User(
    long id,
    String name,
    String email,
    Instant createdAt,
    Instant updatedAt,
    @HasMany @Nullable List<Post> posts) {}
