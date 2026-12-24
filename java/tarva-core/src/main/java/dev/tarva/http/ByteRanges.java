package dev.tarva.http;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// RFC 9110 single-range HTTP `Range: bytes=...` parser and `206 Partial Content` /
/// `416 Range Not Satisfiable` responder for files and in-memory byte arrays.
public final class ByteRanges {

  private ByteRanges() {}

  /// Parses a single `Range: bytes=...` header value against `totalLength`.
  ///
  /// Returns `null` when no range header is present or the unit is not `bytes`. Throws
  /// [IllegalArgumentException] when the range syntax is invalid or unsatisfiable (caller should
  /// answer `416 Range Not Satisfiable`).
  public static @Nullable ByteRange parse(@Nullable String header, long totalLength) {
    if (header == null || header.isBlank()) {
      return null;
    }
    String trimmed = header.strip();
    if (!trimmed.toLowerCase(Locale.ROOT).startsWith("bytes=")) {
      return null;
    }
    if (totalLength <= 0) {
      throw new IllegalArgumentException("empty resource");
    }
    String spec = trimmed.substring("bytes=".length()).strip();
    if (spec.contains(",")) {
      // Multi-range requests fall back to serving the first range or full content; reject malformed.
      spec = spec.substring(0, spec.indexOf(',')).strip();
    }
    int dash = spec.indexOf('-');
    if (dash < 0) {
      throw new IllegalArgumentException("missing '-' in Range header");
    }
    String left = spec.substring(0, dash).strip();
    String right = spec.substring(dash + 1).strip();
    long start;
    long end;
    try {
      if (left.isEmpty()) {
        // Suffix range: bytes=-500 (last 500 bytes)
        long suffix = Long.parseLong(right);
        if (suffix <= 0) {
          throw new IllegalArgumentException("suffix length must be positive");
        }
        start = Math.max(0L, totalLength - suffix);
        end = totalLength - 1;
      } else if (right.isEmpty()) {
        // Open-ended range: bytes=500-
        start = Long.parseLong(left);
        end = totalLength - 1;
      } else {
        start = Long.parseLong(left);
        end = Math.min(Long.parseLong(right), totalLength - 1);
      }
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("invalid byte range numbers", e);
    }
    if (start < 0 || start >= totalLength || end < start) {
      throw new IllegalArgumentException("byte range out of bounds");
    }
    return new ByteRange(start, end, totalLength);
  }

  /// Serves `bytes` honoring an optional `Range` header on `request` (`200`, `206`, or `416`).
  public static Response serveBytes(Request request, byte[] bytes, String contentType) {
    return serveBytes(request, bytes, contentType, null);
  }

  /// [#serveBytes(Request, byte[], String)] for content sent with this `Last-Modified` value. A
  /// range is honored only when `If-Range`, if the request has one, names the same value.
  public static Response serveBytes(
      Request request, byte[] bytes, String contentType, @Nullable String lastModified) {
    ByteRange range;
    try {
      range = parse(rangeHeader(request, lastModified), bytes.length);
    } catch (IllegalArgumentException e) {
      return unsatisfiable(bytes.length);
    }
    if (range == null) {
      return Response.bytes(200, bytes, contentType).withHeader("Accept-Ranges", "bytes");
    }
    byte[] slice = Arrays.copyOfRange(bytes, (int) range.start(), (int) (range.end() + 1));
    return partial(Response.bytes(206, slice, contentType), range);
  }

  /// Serves `path` honoring an optional `Range` header on `request` (`200`, `206`, or `416`),
  /// sending the requested part from disk without reading the file into memory.
  public static Response serveFile(Request request, Path path, String contentType) {
    return serveFile(request, path, contentType, null);
  }

  /// [#serveFile(Request, Path, String)] for a file sent with this `Last-Modified` value. A range
  /// is honored only when `If-Range`, if the request has one, names the same value.
  public static Response serveFile(
      Request request, Path path, String contentType, @Nullable String lastModified) {
    if (!Files.isRegularFile(path)) {
      throw HttpException.notFound();
    }
    long size;
    try {
      size = Files.size(path);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    ByteRange range;
    try {
      range = parse(rangeHeader(request, lastModified), size);
    } catch (IllegalArgumentException e) {
      return unsatisfiable(size);
    }
    if (range == null) {
      return Response.file(path, contentType).withHeader("Accept-Ranges", "bytes");
    }
    return partial(
        new Response(
            206,
            List.of(new Header("Content-Type", contentType)),
            new FileBody(path, range.start(), range.length())),
        range);
  }

  /// The `Range` header, or null when `If-Range` says the client's part is of another version. An
  /// entity tag there never matches: the ones Tarva makes are weak, which rules them out.
  private static @Nullable String rangeHeader(Request request, @Nullable String lastModified) {
    String condition = request.header("If-Range");
    if (condition != null && !condition.strip().equals(lastModified)) {
      return null;
    }
    return request.header("Range");
  }

  private static Response partial(Response response, ByteRange range) {
    return response
        .withHeader("Accept-Ranges", "bytes")
        .withHeader("Content-Range", range.contentRangeHeader())
        .withHeader("Content-Length", Long.toString(range.length()));
  }

  private static Response unsatisfiable(long totalLength) {
    return Response.status(416)
        .withHeader("Accept-Ranges", "bytes")
        .withHeader("Content-Range", "bytes */" + totalLength);
  }
}
