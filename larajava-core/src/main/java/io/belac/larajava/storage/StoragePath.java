package io.belac.larajava.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/// Path normalization, traversal guard, and lightweight MIME type inference for [StorageDisk]s.
public final class StoragePath {

  private StoragePath() {}

  /// Normalizes a relative file path (converts `\`, collapses slashes, strips leading `/`) and
  /// rejects empty paths or `..` traversal segments.
  public static String normalizeFile(String raw) {
    String normalized = normalizeDirectory(raw);
    if (normalized.isEmpty()) {
      throw new StorageException("storage path must not be empty");
    }
    return normalized;
  }

  /// Normalizes a relative directory path (may be empty for the disk root) and rejects `..`
  /// traversal segments or null bytes.
  public static String normalizeDirectory(String raw) {
    if (raw.indexOf('\0') >= 0) {
      throw new StorageException("storage path must not contain null bytes");
    }
    String unified = raw.replace('\\', '/');
    String[] parts = unified.split("/");
    List<String> clean = new ArrayList<>(parts.length);
    for (String part : parts) {
      if (part.isEmpty() || part.equals(".")) {
        continue;
      }
      if (part.equals("..")) {
        throw new StorageException("path traversal ('..') is not permitted: " + raw);
      }
      clean.add(part);
    }
    return String.join("/", clean);
  }

  /// Infers a sensible MIME type from the filename extension.
  public static String guessMimeType(String path) {
    int slash = path.lastIndexOf('/');
    String name = slash >= 0 ? path.substring(slash + 1) : path;
    int dot = name.lastIndexOf('.');
    if (dot < 0 || dot == name.length() - 1) {
      return "application/octet-stream";
    }
    String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
    return switch (ext) {
      case "txt" -> "text/plain; charset=utf-8";
      case "html", "htm" -> "text/html; charset=utf-8";
      case "css" -> "text/css; charset=utf-8";
      case "js", "mjs" -> "application/javascript; charset=utf-8";
      case "json" -> "application/json";
      case "xml" -> "application/xml";
      case "csv" -> "text/csv; charset=utf-8";
      case "md" -> "text/markdown; charset=utf-8";
      case "pdf" -> "application/pdf";
      case "png" -> "image/png";
      case "jpg", "jpeg" -> "image/jpeg";
      case "gif" -> "image/gif";
      case "webp" -> "image/webp";
      case "svg" -> "image/svg+xml";
      case "ico" -> "image/x-icon";
      case "mp4" -> "video/mp4";
      case "mp3" -> "audio/mpeg";
      case "zip" -> "application/zip";
      case "gz" -> "application/gzip";
      default -> "application/octet-stream";
    };
  }
}
