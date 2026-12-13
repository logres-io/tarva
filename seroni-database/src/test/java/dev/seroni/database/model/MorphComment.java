package dev.seroni.database.model;

import org.jspecify.annotations.Nullable;

@Model(table = "morph_comments")
public record MorphComment(
    long id, String commentableType, long commentableId, String body) {}
