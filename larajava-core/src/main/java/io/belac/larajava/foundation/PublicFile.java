package io.belac.larajava.foundation;

import io.belac.larajava.ValueBased;

/// A public file held in memory, with what its response needs. `modified` and `size` say
/// whether the copy is still the file on disk.
@ValueBased
record PublicFile(byte[] content, long modified, long size, String etag, String contentType) {}
