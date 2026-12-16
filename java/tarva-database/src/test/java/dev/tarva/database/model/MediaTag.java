package dev.tarva.database.model;

@Model(table = "media_tags")
public record MediaTag(long id, String name) {}
