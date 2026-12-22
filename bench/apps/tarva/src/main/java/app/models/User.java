package app.models;

import dev.tarva.database.model.Model;
import java.time.Instant;

/// A person who writes posts and comments.
@Model
public record User(long id, String name, String email, Instant createdAt, Instant updatedAt) {}
