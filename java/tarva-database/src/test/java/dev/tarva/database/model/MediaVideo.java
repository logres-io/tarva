package dev.tarva.database.model;

import java.util.List;
import org.jspecify.annotations.Nullable;

@Model(table = "media_videos")
public record MediaVideo(
    long id,
    String title,
    @MorphOne(name = "imageable", type = "video") @Nullable MediaImage thumbnail,
    @MorphMany(name = "commentable", type = "video") @Nullable List<MorphComment> comments,
    @MorphToMany(name = "taggable", table = "taggables", type = "video", relatedColumn = "tag_id")
        @Nullable List<MediaTag> tags,
    @Count("tags") @Nullable Integer tagsCount) {}
