package io.belac.larajava.http;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Binary-safe RFC 7578 `multipart/form-data` parser with zero third-party dependencies.
final class MultipartParser {

  private MultipartParser() {}

  static boolean isMultipart(@Nullable String contentType) {
    return contentType != null
        && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data");
  }

  static MultipartData parse(@Nullable String contentType, byte[] body) {
    if (!isMultipart(contentType) || body.length == 0) {
      return MultipartData.EMPTY;
    }
    String boundary = extractBoundary(contentType);
    if (boundary == null || boundary.isEmpty()) {
      throw HttpException.badRequest("Multipart request is missing a boundary.");
    }
    byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
    Map<String, List<String>> fields = new LinkedHashMap<>();
    Map<String, List<UploadedFile>> files = new LinkedHashMap<>();

    int pos = indexOf(body, delimiter, 0);
    if (pos < 0) {
      return MultipartData.EMPTY;
    }
    while (pos >= 0) {
      int partStart = pos + delimiter.length;
      if (partStart + 1 < body.length && body[partStart] == '-' && body[partStart + 1] == '-') {
        break; // closing boundary --boundary--
      }
      partStart = skipLineBreak(body, partStart);
      int nextDelimiter = indexOf(body, delimiter, partStart);
      if (nextDelimiter < 0) {
        break;
      }
      int partEnd = trimTrailingLineBreak(body, partStart, nextDelimiter);
      parsePart(body, partStart, partEnd, fields, files);
      pos = nextDelimiter;
    }

    return new MultipartData(freeze(fields), freeze(files));
  }

  private static void parsePart(
      byte[] body,
      int start,
      int end,
      Map<String, List<String>> fields,
      Map<String, List<UploadedFile>> files) {
    int headerEnd = findHeaderEnd(body, start, end);
    if (headerEnd < 0) {
      return;
    }
    int bodyStart = headerEnd + (body[headerEnd] == '\r' ? 4 : 2);
    if (bodyStart > end) {
      bodyStart = end;
    }
    String headerBlock = new String(body, start, headerEnd - start, StandardCharsets.UTF_8);
    String disposition = null;
    String partContentType = "application/octet-stream";
    for (String line : headerBlock.split("\r?\n")) {
      int colon = line.indexOf(':');
      if (colon <= 0) {
        continue;
      }
      String name = line.substring(0, colon).strip();
      String value = line.substring(colon + 1).strip();
      if (name.equalsIgnoreCase("Content-Disposition")) {
        disposition = value;
      } else if (name.equalsIgnoreCase("Content-Type")) {
        partContentType = value;
      }
    }
    if (disposition == null) {
      return;
    }
    String fieldName = extractParam(disposition, "name");
    if (fieldName == null || fieldName.isEmpty()) {
      return;
    }
    String filename = extractParam(disposition, "filename");
    byte[] payload = Arrays.copyOfRange(body, bodyStart, end);
    if (filename != null) {
      if (filename.isEmpty() && payload.length == 0) {
        return; // empty browser file input
      }
      files.computeIfAbsent(fieldName, k -> new ArrayList<>(1))
          .add(new UploadedFile(fieldName, filename, partContentType, payload));
    } else {
      fields.computeIfAbsent(fieldName, k -> new ArrayList<>(1))
          .add(new String(payload, StandardCharsets.UTF_8));
    }
  }

  private static @Nullable String extractBoundary(String contentType) {
    return extractParam(contentType, "boundary");
  }

  private static @Nullable String extractParam(String header, String key) {
    String[] segments = header.split(";");
    for (int i = 1; i < segments.length; i++) {
      String seg = segments[i].strip();
      int eq = seg.indexOf('=');
      if (eq <= 0) {
        continue;
      }
      String k = seg.substring(0, eq).strip();
      if (!k.equalsIgnoreCase(key)) {
        continue;
      }
      String v = seg.substring(eq + 1).strip();
      if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
        v = v.substring(1, v.length() - 1).replace("\\\"", "\"");
      }
      return v;
    }
    return null;
  }

  private static int findHeaderEnd(byte[] body, int start, int end) {
    for (int i = start; i + 1 < end; i++) {
      if (i + 3 < end
          && body[i] == '\r' && body[i + 1] == '\n'
          && body[i + 2] == '\r' && body[i + 3] == '\n') {
        return i;
      }
      if (body[i] == '\n' && body[i + 1] == '\n') {
        return i;
      }
    }
    return -1;
  }

  private static int skipLineBreak(byte[] body, int index) {
    if (index + 1 < body.length && body[index] == '\r' && body[index + 1] == '\n') {
      return index + 2;
    }
    if (index < body.length && body[index] == '\n') {
      return index + 1;
    }
    return index;
  }

  private static int trimTrailingLineBreak(byte[] body, int start, int end) {
    if (end - 2 >= start && body[end - 2] == '\r' && body[end - 1] == '\n') {
      return end - 2;
    }
    if (end - 1 >= start && body[end - 1] == '\n') {
      return end - 1;
    }
    return end;
  }

  private static int indexOf(byte[] haystack, byte[] needle, int fromIndex) {
    int max = haystack.length - needle.length;
    byte first = needle[0];
    outer:
    for (int i = Math.max(0, fromIndex); i <= max; i++) {
      if (haystack[i] != first) {
        continue;
      }
      for (int j = 1; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }

  private static <T> Map<String, List<T>> freeze(Map<String, List<T>> map) {
    if (map.isEmpty()) {
      return Map.of();
    }
    Map<String, List<T>> copy = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, List<T>> e : map.entrySet()) {
      copy.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
    }
    return Collections.unmodifiableMap(copy);
  }
}
