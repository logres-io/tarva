package io.belac.larajava.validation;

import io.belac.larajava.http.UploadedFile;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Fluent validation builder for [UploadedFile] uploads (`file`, `image`, `mimes`, `mimeTypes`,
/// `minKb`, `maxKb`, `minBytes`, `maxBytes`).
///
/// ```java
/// FileRules.file().required().image().mimes("png", "jpg").maxKb(2048)
///     .validateOrThrow("avatar", request.file("avatar"));
/// ```
public final class FileRules {

  private boolean required;
  private boolean image;
  private long minBytes = -1;
  private long maxBytes = -1;
  private final Set<String> extensions = new LinkedHashSet<>();
  private final Set<String> mimeTypes = new LinkedHashSet<>();

  private FileRules() {}

  public static FileRules file() {
    return new FileRules();
  }

  public FileRules required() {
    this.required = true;
    return this;
  }

  public FileRules image() {
    this.image = true;
    return this;
  }

  public FileRules mimes(String... allowedExtensions) {
    for (String ext : allowedExtensions) {
      String clean = ext.strip().toLowerCase(Locale.ROOT);
      if (clean.startsWith(".")) {
        clean = clean.substring(1);
      }
      if (!clean.isEmpty()) {
        extensions.add(clean);
      }
    }
    return this;
  }

  public FileRules mimeTypes(String... allowedMimeTypes) {
    for (String mime : allowedMimeTypes) {
      String clean = mime.strip().toLowerCase(Locale.ROOT);
      if (!clean.isEmpty()) {
        mimeTypes.add(clean);
      }
    }
    return this;
  }

  public FileRules minBytes(long bytes) {
    this.minBytes = bytes;
    return this;
  }

  public FileRules maxBytes(long bytes) {
    this.maxBytes = bytes;
    return this;
  }

  public FileRules minKb(long kilobytes) {
    return minBytes(kilobytes * 1024L);
  }

  public FileRules maxKb(long kilobytes) {
    return maxBytes(kilobytes * 1024L);
  }

  /// Validates `file`, appending any errors for `field` to `errors`.
  public void validate(String field, @Nullable UploadedFile file, ValidationErrors errors) {
    String label = field.replace('_', ' ');
    if (file == null || file.isEmpty()) {
      if (required) {
        errors.add(field, "The " + label + " field is required.");
      }
      return;
    }
    if (image && !file.isImage()) {
      errors.add(field, "The " + label + " field must be an image.");
    }
    if (!extensions.isEmpty() && !matchesExtension(file)) {
      errors.add(field, "The " + label + " field must be a file of type: "
          + String.join(", ", extensions) + ".");
    }
    if (!mimeTypes.isEmpty() && !mimeTypes.contains(file.detectedMimeType())) {
      errors.add(field, "The " + label + " field must be a file of MIME type: "
          + String.join(", ", mimeTypes) + ".");
    }
    if (minBytes >= 0 && file.size() < minBytes) {
      errors.add(field, "The " + label + " field must be at least " + minBytes + " bytes.");
    }
    if (maxBytes >= 0 && file.size() > maxBytes) {
      errors.add(field, "The " + label + " field must not be greater than " + maxBytes + " bytes.");
    }
  }

  /// Validates `file` and throws a 422 [ValidationException] if invalid; returns `file`.
  public @Nullable UploadedFile validateOrThrow(String field, @Nullable UploadedFile file) {
    ValidationErrors errors = new ValidationErrors();
    validate(field, file, errors);
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
    return file;
  }

  private boolean matchesExtension(UploadedFile file) {
    String ext = file.extension();
    if (extensions.contains(ext)) {
      return true;
    }
    // Accept jpg <-> jpeg equivalence when magic bytes match JPEG
    String mime = file.detectedMimeType();
    if ("image/jpeg".equals(mime) && (extensions.contains("jpg") || extensions.contains("jpeg"))) {
      return true;
    }
    if ("image/png".equals(mime) && extensions.contains("png")) {
      return true;
    }
    if ("image/gif".equals(mime) && extensions.contains("gif")) {
      return true;
    }
    if ("image/webp".equals(mime) && extensions.contains("webp")) {
      return true;
    }
    if ("application/pdf".equals(mime) && extensions.contains("pdf")) {
      return true;
    }
    return false;
  }
}
