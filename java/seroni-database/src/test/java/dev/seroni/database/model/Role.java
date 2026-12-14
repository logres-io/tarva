package dev.seroni.database.model;

import dev.seroni.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A role, the other side of [User#roles()] through the `role_members` pivot.
@ValueBased
@Model
public record Role(
    long id,
    String name,
    @BelongsToMany(table = "role_members", relatedColumn = "member_id") @Nullable List<User> members) {}
