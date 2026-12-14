package dev.seroni.database.vertx;

import dev.seroni.database.model.HasMany;
import dev.seroni.database.model.Model;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@Model
public record PgUser(
    long id,
    String name,
    String email,
    Instant createdAt,
    Instant updatedAt,
    @HasMany @Nullable List<PgArticle> pgArticles) {}
