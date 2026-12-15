package dev.tarva.storage;

import dev.tarva.ValueBased;
import java.time.Instant;

/// File metadata returned by [StorageDisk#metadata(String)].
@ValueBased
public record FileMetadata(
    String path,
    long size,
    Instant lastModified,
    String contentType,
    Visibility visibility) {}
