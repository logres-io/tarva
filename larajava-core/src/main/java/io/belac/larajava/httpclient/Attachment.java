package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/// A file attached to a multipart HTTP request via `PendingRequest.attach(field, attachment)`.
@ValueBased
public record Attachment(
    String filename,
    @Nullable String contentType,
    @Nullable byte[] bytes,
    @Nullable Path path) {

  public static Attachment of(byte[] bytes, String filename) {
    return new Attachment(filename, guessMime(filename), bytes, null);
  }

  public static Attachment file(Path path) {
    String name = path.getFileName() == null ? "file" : path.getFileName().toString();
    return new Attachment(name, guessMime(name), null, path);
  }

  public Attachment as(String newFilename) {
    return new Attachment(newFilename, contentType, bytes, path);
  }

  public Attachment withMime(String mime) {
    return new Attachment(filename, mime, bytes, path);
  }

  public byte[] readBytes() {
    if (bytes != null) {
      return bytes;
    }
    if (path != null) {
      try {
        return Files.readAllBytes(path);
      } catch (IOException e) {
        throw new UncheckedIOException("failed to read attachment " + path, e);
      }
    }
    return new byte[0];
  }

  public String resolvedContentType() {
    return contentType != null && !contentType.isEmpty() ? contentType : "application/octet-stream";
  }

  private static String guessMime(String filename) {
    String lower = filename.toLowerCase(java.util.Locale.ROOT);
    if (lower.endsWith(".json")) return "application/json";
    if (lower.endsWith(".txt")) return "text/plain";
    if (lower.endsWith(".csv")) return "text/csv";
    if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
    if (lower.endsWith(".pdf")) return "application/pdf";
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".webp")) return "image/webp";
    if (lower.endsWith(".svg")) return "image/svg+xml";
    if (lower.endsWith(".zip")) return "application/zip";
    return "application/octet-stream";
  }
}
