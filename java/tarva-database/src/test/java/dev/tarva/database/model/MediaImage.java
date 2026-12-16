package dev.tarva.database.model;

@Model(table = "media_images")
public record MediaImage(long id, String imageableType, long imageableId, String url) {}
