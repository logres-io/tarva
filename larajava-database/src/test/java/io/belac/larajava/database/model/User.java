package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A user: database defaults, timestamps, has-one, has-many, a renamed pivot and a count.
@ValueBased
@Model
public record User(
    long id,
    String name,
    String email,
    @DbDefault boolean admin,
    @DbDefault BigDecimal credit,
    Instant createdAt,
    Instant updatedAt,
    @HasOne @Nullable Profile profile,
    @HasMany @Nullable List<Post> posts,
    @BelongsToMany(table = "role_members", parentColumn = "member_id") @Nullable List<Role> roles,
    @Count("posts") @Nullable Integer postsCount) {}
