package dev.tarva.database.vertx;

import dev.tarva.database.model.BelongsTo;
import dev.tarva.database.model.Model;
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
