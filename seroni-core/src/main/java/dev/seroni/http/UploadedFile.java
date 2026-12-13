package dev.seroni.http;

import dev.seroni.ValueBased;
import dev.seroni.storage.Storage;
import dev.seroni.storage.StorageDisk;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// A file uploaded in a `multipart/form-data` request.
///
/// MIME detection ([#detectedMimeType()] and [#isImage()]) inspects the file's magic bytes rather
/// than trusting the client-supplied `Content-Type` header alone.
@ValueBased
public record UploadedFile(
    String fieldName,
    String originalName,
    String clientContentType,
    byte[] bytes) {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final HexFormat HEX = HexFormat.of();
  // Minimal valid 1x1 transparent PNG (67 bytes) so magic-byte image detection passes in tests.
  private static final byte[] TINY_PNG = HexFormat.of().parseHex(
      "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
          + "0000000a49444154789c63000100000500010d0a2db40000000049454e44ae426082");

  public UploadedFile {
    bytes = bytes.clone();
  }

  /// Creates an in-memory [UploadedFile] (useful in tests and [dev.seroni.testing.TestClient]).
  public static UploadedFile of(
      String fieldName, String originalName, String contentType, byte[] bytes) {
    return new UploadedFile(fieldName, originalName, contentType, bytes);
  }

  /// Creates a synthetic test upload of `kilobytes` KB, matching Laravel's `UploadedFile::fake()->create()`.
  public static UploadedFile fake(String fieldName, String originalName, int kilobytes) {
    int size = Math.max(0, kilobytes) * 1024;
    byte[] payload = new byte[size];
    Arrays.fill(payload, (byte) 'a');
    String contentType = originalName.endsWith(".pdf")
        ? "application/pdf"
        : originalName.endsWith(".csv")
            ? "text/csv"
            : "application/octet-stream";
    if (originalName.endsWith(".pdf") && size >= 5) {
      byte[] pdf = "%PDF-".getBytes(StandardCharsets.US_ASCII);
      System.arraycopy(pdf, 0, payload, 0, pdf.length);
    }
    return new UploadedFile(fieldName, originalName, contentType, payload);
  }

  /// Creates a valid 1x1 PNG test upload, matching Laravel's `UploadedFile::fake()->image()`.
  public static UploadedFile fakeImage(String fieldName, String originalName) {
    return new UploadedFile(fieldName, originalName, "image/png", TINY_PNG);
  }

  public long size() {
    return bytes.length;
  }

  public boolean isEmpty() {
    return bytes.length == 0;
  }

  /// The raw bytes (defensive copy).
  @Override
  public byte[] bytes() {
    return bytes.clone();
  }

  public InputStream inputStream() {
    return new ByteArrayInputStream(bytes);
  }

  /// Lowercase extension from [#originalName()] without the leading dot, or empty string if none.
  public String extension() {
    String clean = originalName;
    int slash = Math.max(clean.lastIndexOf('/'), clean.lastIndexOf('\\'));
    if (slash >= 0) {
      clean = clean.substring(slash + 1);
    }
    int dot = clean.lastIndexOf('.');
    if (dot <= 0 || dot == clean.length() - 1) {
      return "";
    }
    return clean.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  /// Sniffs the MIME type from magic bytes, falling back to [#clientContentType()] if unrecognized.
  public String detectedMimeType() {
    String sniffed = sniffMagicBytes(bytes);
    if (sniffed != null) {
      return sniffed;
    }
    if (!clientContentType.isBlank()) {
      int semi = clientContentType.indexOf(';');
      return (semi >= 0 ? clientContentType.substring(0, semi) : clientContentType)
          .strip()
          .toLowerCase(Locale.ROOT);
    }
    return "application/octet-stream";
  }

  /// Whether the file's magic bytes identify a standard web image (PNG, JPEG, GIF, WebP, BMP, SVG).
  public boolean isImage() {
    String sniffed = sniffMagicBytes(bytes);
    return sniffed != null && sniffed.startsWith("image/");
  }

  /// Generates a collision-resistant random filename preserving the original extension.
  public String hashName() {
    byte[] raw = new byte[20];
    RANDOM.nextBytes(raw);
    String ext = extension();
    return ext.isEmpty() ? HEX.formatHex(raw) : HEX.formatHex(raw) + "." + ext;
  }

  /// Stores the file under `directory` on the default [Storage] disk with a random [#hashName()].
  public String store(String directory) {
    return storeAs(directory, hashName());
  }

  /// Stores the file under `directory/name` on the default [Storage] disk.
  public String storeAs(String directory, String name) {
    return storeOn(Storage.disk(), directory, name);
  }

  /// Stores the file under `directory` on the named [Storage] disk with a random [#hashName()].
  public String storeOn(String diskName, String directory) {
    return storeOn(Storage.disk(diskName), directory, hashName());
  }

  /// Stores the file under `directory/name` on `disk`.
  public String storeOn(StorageDisk disk, String directory, String name) {
    String dir = directory.strip();
    while (dir.startsWith("/")) {
      dir = dir.substring(1);
    }
    while (dir.endsWith("/")) {
      dir = dir.substring(0, dir.length() - 1);
    }
    String path = dir.isEmpty() ? name : dir + "/" + name;
    disk.put(path, bytes);
    return path;
  }

  private static @Nullable String sniffMagicBytes(byte[] data) {
    int n = data.length;
    if (n >= 8
        && (data[0] & 0xFF) == 0x89
        && data[1] == 0x50
        && data[2] == 0x4E
        && data[3] == 0x47
        && data[4] == 0x0D
        && data[5] == 0x0A
        && data[6] == 0x1A
        && data[7] == 0x0A) {
      return "image/png";
    }
    if (n >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
      return "image/jpeg";
    }
    if (n >= 6
        && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'
        && (data[4] == '7' || data[4] == '9') && data[5] == 'a') {
      return "image/gif";
    }
    if (n >= 12
        && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
        && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
      return "image/webp";
    }
    if (n >= 2 && data[0] == 'B' && data[1] == 'M') {
      return "image/bmp";
    }
    if (n >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F' && data[4] == '-') {
      return "application/pdf";
    }
    if (n >= 4 && data[0] == 'P' && data[1] == 'K' && (data[2] == 3 || data[2] == 5 || data[2] == 7)
        && (data[3] == 4 || data[3] == 6 || data[3] == 8)) {
      return "application/zip";
    }
    if (n >= 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
      return "application/gzip";
    }
    if (n >= 4) {
      String head = new String(data, 0, Math.min(n, 256), StandardCharsets.UTF_8)
          .stripLeading()
          .toLowerCase(Locale.ROOT);
      if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))) {
        return "image/svg+xml";
      }
    }
    return null;
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof UploadedFile f
        && fieldName.equals(f.fieldName)
        && originalName.equals(f.originalName)
        && clientContentType.equals(f.clientContentType)
        && Arrays.equals(bytes, f.bytes);
  }

  @Override
  public int hashCode() {
    int h = fieldName.hashCode();
    h = 31 * h + originalName.hashCode();
    h = 31 * h + clientContentType.hashCode();
    return 31 * h + Arrays.hashCode(bytes);
  }

  @Override
  public String toString() {
    return "UploadedFile[field=" + fieldName + ", name=" + originalName + ", size=" + bytes.length + "]";
  }
}
