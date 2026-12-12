package app.models;

import io.belac.larajava.database.model.Model;
import java.time.Instant;

/// A person who writes posts and comments.
@Model
public record User(long id, String name, String email, Instant createdAt, Instant updatedAt) {}
