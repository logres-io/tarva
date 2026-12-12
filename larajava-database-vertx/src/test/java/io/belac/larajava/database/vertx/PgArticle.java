package io.belac.larajava.database.vertx;

import io.belac.larajava.database.model.BelongsTo;
import io.belac.larajava.database.model.Model;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Model
public record PgArticle(
    long id,
    long pgUserId,
    String title,
    String body,
    @Nullable Instant publishedAt,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable PgUser pgUser) {}
