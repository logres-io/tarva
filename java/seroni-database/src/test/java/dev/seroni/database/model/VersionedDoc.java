package dev.seroni.database.model;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Model(table = "versioned_docs")
@SoftDeletes
public record VersionedDoc(
    long id,
    String title,
    @Version int rev,
    @Nullable Instant deletedAt) {}
