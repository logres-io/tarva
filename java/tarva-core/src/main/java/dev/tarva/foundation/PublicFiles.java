package dev.tarva.foundation;

import dev.tarva.http.ByteRanges;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.http.UrlCodec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/// Serves the files of the public directory, such as `public/build/assets/app-4f2a.js` and
/// `public/robots.txt`, to `GET` and `HEAD` requests that matched no route.
///
/// Files up to 2 MiB are kept in memory, up to 32 MiB in all, and read again when they change
/// on disk; larger ones are sent from disk. A path with a `..` segment or a segment that
/// starts with a dot is never served, so `public/build/.vite/manifest.json` stays private.
final class PublicFiles {

  private static final long MAX_CACHED_FILE = 2L * 1024 * 1024;
  private static final long MAX_CACHED_TOTAL = 32L * 1024 * 1024;
  private static final String IMMUTABLE = "public, max-age=31536000, immutable";

  private final Path root;
  private final ConcurrentHashMap<String, PublicFile> cache = new ConcurrentHashMap<>();
  private final AtomicLong cachedBytes = new AtomicLong();

  private PublicFiles(Path root) {
    this.root = root;
  }

  /// The files of `dir`, or null when there is no such directory to serve from.
  static @Nullable PublicFiles of(Path dir) {
    Path root = dir.toAbsolutePath().normalize();
    return Files.isDirectory(root) ? new PublicFiles(root) : null;
  }

  /// The response for the file the request's path names, or null when it names none.
  @Nullable Response serve(Request request) {
    String path = UrlCodec.decodeSegment(request.path());
    if (path == null || !servable(path)) {
      return null;
    }
    Path file = root.resolve(path.substring(1)).normalize();
    if (!file.startsWith(root)) {
      return null;
    }
    try {
      BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
      if (attrs.isDirectory()) {
        file = file.resolve("index.html");
        attrs = Files.readAttributes(file, BasicFileAttributes.class);
      }
      if (!attrs.isRegularFile()) {
        return null;
      }
      long modified = attrs.lastModifiedTime().toMillis();
      String etag =
          "W/\"" + Long.toHexString(attrs.size()) + "-" + Long.toHexString(modified) + "\"";
      String lastModified =
          DateTimeFormatter.RFC_1123_DATE_TIME.format(
              Instant.ofEpochMilli(modified).atOffset(ZoneOffset.UTC));
      Response response;
      if (matches(request.header("If-None-Match"), etag)) {
        response = Response.status(304);
      } else if (attrs.size() > MAX_CACHED_FILE) {
        response = ByteRanges.serveFile(request, file, contentType(file.toString()), lastModified);
      } else {
        PublicFile found = load(file, attrs);
        response =
            ByteRanges.serveBytes(request, found.content(), found.contentType(), lastModified);
      }
      response = response.withHeader("ETag", etag).withHeader("Last-Modified", lastModified);
      if (path.startsWith("/build/assets/")) {
        // Vite names these files after their contents, so a URL never changes what it serves.
        response = response.withHeader("Cache-Control", IMMUTABLE);
      }
      return response.withHeader("X-Content-Type-Options", "nosniff");
    } catch (IOException e) {
      return null;
    }
  }

  private PublicFile load(Path file, BasicFileAttributes attrs) throws IOException {
    String key = file.toString();
    long modified = attrs.lastModifiedTime().toMillis();
    long size = attrs.size();
    PublicFile cached = cache.get(key);
    if (cached != null && cached.modified() == modified && cached.size() == size) {
      return cached;
    }
    byte[] content = Files.readAllBytes(file);
    PublicFile read = new PublicFile(content, modified, size, contentType(key));
    if (content.length <= MAX_CACHED_FILE) {
      long before = cached == null ? 0 : cached.content().length;
      if (cachedBytes.addAndGet(content.length - before) <= MAX_CACHED_TOTAL) {
        cache.put(key, read);
      } else {
        cachedBytes.addAndGet(before - content.length);
        if (cached != null && cache.remove(key, cached)) {
          cachedBytes.addAndGet(-before);
        }
      }
    }
    return read;
  }

  /// Whether a path may name a public file: absolute, with no empty, `..` or dot-led segment
  /// and no backslash or control character.
  private static boolean servable(String path) {
    if (path.length() < 2 || path.charAt(0) != '/') {
      return false;
    }
    boolean segmentStart = false;
    for (int i = 0; i < path.length(); i++) {
      char c = path.charAt(i);
      if (c == '/') {
        if (segmentStart && i != path.length() - 1) {
          return false;
        }
        segmentStart = true;
        continue;
      }
      if (c < 0x20 || c == '\\' || c == 0x7f || (segmentStart && c == '.')) {
        return false;
      }
      segmentStart = false;
    }
    return true;
  }

  private static boolean matches(@Nullable String ifNoneMatch, String etag) {
    if (ifNoneMatch == null) {
      return false;
    }
    if (ifNoneMatch.strip().equals("*")) {
      return true;
    }
    // A weak comparison: the validator matches with or without its W/ prefix.
    return ifNoneMatch.contains(etag.substring(2));
  }

  private static String contentType(String name) {
    int dot = name.lastIndexOf('.');
    String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    return switch (extension) {
      case "js", "mjs" -> "text/javascript; charset=utf-8";
      case "css" -> "text/css; charset=utf-8";
      case "html", "htm" -> "text/html; charset=utf-8";
      case "json", "map" -> "application/json";
      case "webmanifest" -> "application/manifest+json";
      case "txt" -> "text/plain; charset=utf-8";
      case "xml" -> "application/xml";
      case "svg" -> "image/svg+xml";
      case "png" -> "image/png";
      case "jpg", "jpeg" -> "image/jpeg";
      case "gif" -> "image/gif";
      case "webp" -> "image/webp";
      case "avif" -> "image/avif";
      case "ico" -> "image/x-icon";
      case "woff2" -> "font/woff2";
      case "woff" -> "font/woff";
      case "ttf" -> "font/ttf";
      case "otf" -> "font/otf";
      case "wasm" -> "application/wasm";
      case "pdf" -> "application/pdf";
      case "mp4" -> "video/mp4";
      case "webm" -> "video/webm";
      case "mp3" -> "audio/mpeg";
      default -> "application/octet-stream";
    };
  }
}
