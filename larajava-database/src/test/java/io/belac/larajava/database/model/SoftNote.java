package io.belac.larajava.database.model;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Model(table = "soft_notes")
@SoftDeletes
public record SoftNote(
    long id,
    long articleId,
    String body,
    @Nullable Instant deletedAt,
    @BelongsTo(foreignKey = "article_id") @Nullable SoftArticle article) {}
