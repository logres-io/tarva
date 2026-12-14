package dev.seroni.http;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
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
    String rangeHeader = request.header("Range");
    if (rangeHeader == null || rangeHeader.isBlank()) {
      return Response.bytes(200, bytes, contentType).withHeader("Accept-Ranges", "bytes");
    }
    ByteRange range;
    try {
      range = parse(rangeHeader, bytes.length);
    } catch (IllegalArgumentException e) {
      return unsatisfiable(bytes.length);
    }
    if (range == null) {
      return Response.bytes(200, bytes, contentType).withHeader("Accept-Ranges", "bytes");
    }
    byte[] slice = Arrays.copyOfRange(bytes, (int) range.start(), (int) (range.end() + 1));
    return Response.bytes(206, slice, contentType)
        .withHeader("Accept-Ranges", "bytes")
        .withHeader("Content-Range", range.contentRangeHeader())
        .withHeader("Content-Length", Long.toString(slice.length));
  }

  /// Serves `path` honoring an optional `Range` header on `request` (`200`, `206`, or `416`),
  /// seeking directly to the requested byte offset without reading the whole file into memory.
  public static Response serveFile(Request request, Path path, String contentType) {
    if (!Files.isRegularFile(path)) {
      throw HttpException.notFound();
    }
    long size;
    try {
      size = Files.size(path);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    String rangeHeader = request.header("Range");
    if (rangeHeader == null || rangeHeader.isBlank()) {
      return Response.file(path, contentType).withHeader("Accept-Ranges", "bytes");
    }
    ByteRange range;
    try {
      range = parse(rangeHeader, size);
    } catch (IllegalArgumentException e) {
      return unsatisfiable(size);
    }
    if (range == null) {
      return Response.file(path, contentType).withHeader("Accept-Ranges", "bytes");
    }
    long len = range.length();
    if (len <= 2 * 1024 * 1024) {
      byte[] chunk = readSlice(path, range.start(), (int) len);
      return Response.bytes(206, chunk, contentType)
          .withHeader("Accept-Ranges", "bytes")
          .withHeader("Content-Range", range.contentRangeHeader())
          .withHeader("Content-Length", Long.toString(chunk.length));
    }
    return Response.stream(
            contentType,
            out -> {
              try (SeekableByteChannel ch = Files.newByteChannel(path, StandardOpenOption.READ)) {
                ch.position(range.start());
                byte[] buf = new byte[65536];
                ByteBuffer bb = ByteBuffer.wrap(buf);
                long remaining = len;
                while (remaining > 0) {
                  bb.clear();
                  if (remaining < buf.length) {
                    bb.limit((int) remaining);
                  }
                  int n = ch.read(bb);
                  if (n <= 0) {
                    break;
                  }
                  out.write(buf, 0, n);
                  remaining -= n;
                }
              }
            })
        .withStatus(206)
        .withHeader("Accept-Ranges", "bytes")
        .withHeader("Content-Range", range.contentRangeHeader())
        .withHeader("Content-Length", Long.toString(len));
  }

  private static Response unsatisfiable(long totalLength) {
    return Response.status(416)
        .withHeader("Accept-Ranges", "bytes")
        .withHeader("Content-Range", "bytes */" + totalLength);
  }

  private static byte[] readSlice(Path path, long start, int length) {
    byte[] out = new byte[length];
    try (SeekableByteChannel ch = Files.newByteChannel(path, StandardOpenOption.READ)) {
      ch.position(start);
      ByteBuffer bb = ByteBuffer.wrap(out);
      while (bb.hasRemaining()) {
        int n = ch.read(bb);
        if (n < 0) {
          break;
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out;
  }
}
