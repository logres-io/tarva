package io.belac.larajava.storage;

import io.belac.larajava.ValueBased;
import java.time.Instant;

/// Immutable in-memory file entry held inside [MemoryDisk].
@ValueBased
record MemoryFileEntry(
    byte[] data, Instant lastModified, String contentType, Visibility visibility) {}
