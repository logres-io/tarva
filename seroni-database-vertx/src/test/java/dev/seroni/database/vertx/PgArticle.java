package dev.seroni.database.vertx;

import dev.seroni.database.model.BelongsTo;
import dev.seroni.database.model.Model;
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
