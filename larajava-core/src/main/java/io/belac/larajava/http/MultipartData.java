package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.util.List;
import java.util.Map;

/// Parsed `multipart/form-data` text fields and uploaded files.
@ValueBased
record MultipartData(
    Map<String, List<String>> fields,
    Map<String, List<UploadedFile>> files) {

  static final MultipartData EMPTY = new MultipartData(Map.of(), Map.of());
}
