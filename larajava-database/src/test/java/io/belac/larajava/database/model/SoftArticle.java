package io.belac.larajava.database.model;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@Model(table = "soft_articles")
@SoftDeletes
public record SoftArticle(
    long id,
    String title,
    @Nullable Instant deletedAt,
    Instant createdAt,
    Instant updatedAt,
    @HasMany(foreignKey = "article_id") @Nullable List<SoftNote> notes,
    @Count("notes") @Nullable Integer notesCount) {}
