package dev.seroni.storage;

import dev.seroni.ValueBased;
import java.time.Instant;

/// Immutable in-memory file entry held inside [MemoryDisk].
@ValueBased
record MemoryFileEntry(
    byte[] data, Instant lastModified, String contentType, Visibility visibility) {}
