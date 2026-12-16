package dev.tarva.database.model;

import java.util.List;
import org.jspecify.annotations.Nullable;

@Model(table = "media_articles")
public record MediaArticle(
    long id,
    String title,
    @MorphOne(name = "imageable", type = "article") @Nullable MediaImage cover,
    @MorphMany(name = "commentable", type = "article") @Nullable List<MorphComment> comments,
    @MorphToMany(name = "taggable", table = "taggables", type = "article", relatedColumn = "tag_id")
        @Nullable List<MediaTag> tags,
    @Count("comments") @Nullable Integer commentsCount,
    @Count("tags") @Nullable Integer tagsCount,
    @Exists("tags") @Nullable Boolean hasTags) {}
