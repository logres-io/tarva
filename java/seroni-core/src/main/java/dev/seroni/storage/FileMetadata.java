package dev.seroni.storage;

import dev.seroni.ValueBased;
import java.time.Instant;

/// File metadata returned by [StorageDisk#metadata(String)].
@ValueBased
public record FileMetadata(
    String path,
    long size,
    Instant lastModified,
    String contentType,
    Visibility visibility) {}
