package io.belac.larajava.database.vertx;

import io.belac.larajava.database.model.HasMany;
import io.belac.larajava.database.model.Model;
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
