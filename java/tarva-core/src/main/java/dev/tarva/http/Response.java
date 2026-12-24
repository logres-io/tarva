package dev.tarva.http;

import dev.tarva.ValueBased;
import dev.tarva.foundation.Current;
import dev.tarva.json.Json;
import dev.tarva.session.Session;
import dev.tarva.validation.ValidationErrors;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// An HTTP response. Immutable: every `with…` method returns a new one.
@ValueBased
public record Response(int status, List<Header> headers, ResponseBody body) {

  // One list per common content type, shared by every response of that type.
  private static final List<Header> TEXT_HEADERS =
      List.of(new Header("Content-Type", "text/plain; charset=utf-8"));
  private static final List<Header> HTML_HEADERS =
      List.of(new Header("Content-Type", "text/html; charset=utf-8"));
  private static final List<Header> JSON_HEADERS =
      List.of(new Header("Content-Type", "application/json"));

  public Response {
    if (status < 100 || status > 599) {
      throw new IllegalArgumentException("an HTTP status is 100-599, not " + status);
    }
    headers = List.copyOf(headers);
  }

  /// `200` with a plain-text body.
  public static Response text(String text) {
    return new Response(200, TEXT_HEADERS, new BytesBody(text.getBytes(StandardCharsets.UTF_8)));
  }

  /// `200` with an HTML body.
  public static Response html(String html) {
    return new Response(200, HTML_HEADERS, new BytesBody(html.getBytes(StandardCharsets.UTF_8)));
  }

  /// `200` with a value written as JSON.
  public static Response json(Object value) {
    return json(200, value);
  }

  /// A status with a value written as JSON.
  public static Response json(int status, Object value) {
    return new Response(status, JSON_HEADERS, Json.writeBody(value));
  }

  /// A status with raw bytes and a content type.
  public static Response bytes(int status, byte[] content, String contentType) {
    return new Response(
        status, List.of(new Header("Content-Type", contentType)), new BytesBody(content));
  }

  /// Serves a file from disk inline with its probed MIME type (404 if missing or not a file).
  public static Response file(Path path) {
    return file(path, probeContentType(path));
  }

  /// Serves a file from disk inline with an explicit `contentType`.
  public static Response file(Path path, String contentType) {
    long size = requireRegularFileSize(path);
    return new Response(
        200,
        List.of(
            new Header("Content-Type", contentType),
            new Header("Content-Length", Long.toString(size))),
        new FileBody(path, size));
  }

  /// Serves a file as an attachment download using its filename.
  public static Response download(Path path) {
    Path fileName = path.getFileName();
    return download(path, fileName == null ? "download" : fileName.toString());
  }

  /// Serves a file as an attachment download with `downloadName`.
  public static Response download(Path path, String downloadName) {
    long size = requireRegularFileSize(path);
    return new Response(
        200,
        List.of(
            new Header("Content-Type", probeContentType(path)),
            new Header("Content-Length", Long.toString(size)),
            new Header("Content-Disposition", attachmentHeader(downloadName))),
        new FileBody(path, size));
  }

  /// Streams a chunked response body produced by `writer`.
  public static Response stream(String contentType, StreamWriter writer) {
    return new Response(
        200,
        List.of(new Header("Content-Type", contentType)),
        new StreamBody(writer));
  }

  /// Serves a local file with automatic `Range: bytes=...` (`206 Partial Content` / `416`) support.
  public static Response file(Request request, Path path) {
    return ByteRanges.serveFile(request, path, probeContentType(path));
  }

  /// Serves a local file with an explicit content type and `Range: bytes=...` support.
  public static Response file(Request request, Path path, String contentType) {
    return ByteRanges.serveFile(request, path, contentType);
  }

  /// Streams a chunked attachment download produced by `writer`.
  public static Response streamDownload(
      String downloadName, String contentType, StreamWriter writer) {
    return new Response(
        200,
        List.of(
            new Header("Content-Type", contentType),
            new Header("Content-Disposition", attachmentHeader(downloadName))),
        new StreamBody(writer));
  }

  /// Streams Server-Sent Events (`text/event-stream`) produced by `writer`.
  public static Response streamEvents(SseWriter writer) {
    return new Response(
        200,
        List.of(
            new Header("Content-Type", "text/event-stream; charset=utf-8"),
            new Header("Cache-Control", "no-cache"),
            new Header("Connection", "keep-alive"),
            new Header("X-Accel-Buffering", "no")),
        new StreamBody(out -> writer.write(new SseStream(out))));
  }

  private static long requireRegularFileSize(Path path) {
    if (!Files.isRegularFile(path)) {
      throw HttpException.notFound();
    }
    try {
      return Files.size(path);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String probeContentType(Path path) {
    try {
      String detected = Files.probeContentType(path);
      if (detected != null && !detected.isBlank()) {
        return detected;
      }
    } catch (IOException ignored) {
    }
    String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
    if (name.endsWith(".txt")) return "text/plain; charset=utf-8";
    if (name.endsWith(".html") || name.endsWith(".htm")) return "text/html; charset=utf-8";
    if (name.endsWith(".json")) return "application/json";
    if (name.endsWith(".csv")) return "text/csv; charset=utf-8";
    if (name.endsWith(".pdf")) return "application/pdf";
    if (name.endsWith(".png")) return "image/png";
    if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
    return "application/octet-stream";
  }

  private static String attachmentHeader(String filename) {
    String clean = filename.replace("\r", "").replace("\n", "").replace("\"", "'").replace("\\", "_");
    int slash = clean.lastIndexOf('/');
    if (slash >= 0) {
      clean = clean.substring(slash + 1);
    }
    if (clean.isEmpty()) {
      clean = "download";
    }
    return "attachment; filename=\"" + clean + "\"";
  }

  /// A status with no body.
  public static Response status(int status) {
    return new Response(status, List.of(), EmptyBody.INSTANCE);
  }

  /// `204 No Content`.
  public static Response noContent() {
    return status(204);
  }

  /// `302 Found` to a location.
  public static Response redirect(String location) {
    return redirect(location, 302);
  }

  /// A redirect with a chosen status (301, 302, 303, 307 or 308).
  public static Response redirect(String location, int status) {
    return new Response(status, List.of(new Header("Location", location)), EmptyBody.INSTANCE);
  }

  /// A copy with another status.
  public Response withStatus(int newStatus) {
    return new Response(newStatus, headers, body);
  }

  /// A copy with this header set, replacing any header of the same name.
  public Response withHeader(String name, String value) {
    Header added = new Header(name, value);
    int size = headers.size();
    if (size == 0) {
      return new Response(status, List.of(added), body);
    }
    if (size == 1) {
      Header only = headers.getFirst();
      return new Response(
          status,
          only.name().equalsIgnoreCase(name) ? List.of(added) : List.of(only, added),
          body);
    }
    Header[] next = new Header[size + 1];
    int n = 0;
    for (int i = 0; i < size; i++) {
      Header h = headers.get(i);
      if (!h.name().equalsIgnoreCase(name)) {
        next[n++] = h;
      }
    }
    next[n++] = added;
    return new Response(status, List.of(n == next.length ? next : Arrays.copyOf(next, n)), body);
  }

  /// A copy with this header appended without removing existing headers of the same name.
  public Response withAddedHeader(String name, String value) {
    Header added = new Header(name, value);
    int size = headers.size();
    if (size == 0) {
      return new Response(status, List.of(added), body);
    }
    Header[] next = new Header[size + 1];
    for (int i = 0; i < size; i++) {
      next[i] = headers.get(i);
    }
    next[size] = added;
    return new Response(status, List.of(next), body);
  }

  /// Attaches a cookie, replacing any cookie on this response with the same name, path and domain.
  public Response withCookie(Cookie cookie) {
    String formatted = cookie.toSetCookieHeader();
    Header added = new Header("Set-Cookie", formatted);
    int size = headers.size();
    if (size == 0) {
      return new Response(status, List.of(added), body);
    }
    Header[] next = new Header[size + 1];
    int n = 0;
    for (int i = 0; i < size; i++) {
      Header h = headers.get(i);
      if (h.name().equalsIgnoreCase("Set-Cookie")) {
        Cookie existing = CookieCodec.parseSetCookie(h.value());
        if (existing != null && existing.sameIdentity(cookie)) {
          continue;
        }
      }
      next[n++] = h;
    }
    next[n++] = added;
    return new Response(status, List.of(n == next.length ? next : Arrays.copyOf(next, n)), body);
  }

  /// Attaches a browser-session cookie (`Cookie.session(name, value)`).
  public Response withCookie(String name, String value) {
    return withCookie(Cookie.session(name, value));
  }

  /// Removes a cookie by sending an expired cookie with the same name.
  public Response withoutCookie(String name) {
    return withCookie(Cookie.forget(name));
  }

  /// Removes a cookie by sending an expired cookie with the same name, path and domain.
  public Response withoutCookie(Cookie cookie) {
    return withCookie(Cookie.forget(cookie.name())
        .withPath(cookie.path())
        .withDomain(cookie.domain())
        .withSecure(cookie.secure())
        .withHttpOnly(cookie.httpOnly())
        .withSameSite(cookie.sameSite()));
  }

  /// Every outgoing cookie on this response, in order.
  public List<Cookie> cookies() {
    List<Cookie> out = null;
    for (int i = 0, n = headers.size(); i < n; i++) {
      Header h = headers.get(i);
      if (h.name().equalsIgnoreCase("Set-Cookie")) {
        Cookie c = CookieCodec.parseSetCookie(h.value());
        if (c != null) {
          if (out == null) {
            out = new ArrayList<>(2);
          }
          out.add(c);
        }
      }
    }
    return out == null ? List.of() : List.copyOf(out);
  }

  /// Flashes `key` -> `value` to the current session for the next request (commonly chained on a
  /// redirect: `Redirect.to("/posts").with("status", "Saved.")`).
  public Response with(String key, @Nullable Object value) {
    Session.current().flash(key, value);
    return this;
  }

  /// Flashes sanitized request input to the current session so a form can repopulate after a
  /// redirect.
  public Response withInput() {
    Session.current().flashInput(Current.request());
    return this;
  }

  /// Flashes a single field validation error to the current session for the next request.
  public Response withError(String field, String message) {
    Session.current().flashError(field, message);
    return this;
  }

  /// Flashes validation errors to the current session for the next request.
  public Response withErrors(ValidationErrors errors) {
    Session.current().flashErrors(errors);
    return this;
  }

  /// A copy with the same headers and no body (used for HEAD).
  public Response withoutBody() {
    return new Response(status, headers, EmptyBody.INSTANCE);
  }

  /// The first value of a header, or null.
  public @Nullable String header(String name) {
    for (Header h : headers) {
      if (h.name().equalsIgnoreCase(name)) {
        return h.value();
      }
    }
    return null;
  }

  /// The body as bytes; empty for no body. For [FileBody] or [StreamBody], materializes the
  /// full content (primarily for tests and in-memory inspection).
  public byte[] bodyBytes() {
    return switch (body) {
      case BytesBody b -> b.content();
      case ByteChunksBody c -> c.toByteArray();
      case ViewBody v -> v.content();
      case EmptyBody e -> new byte[0];
      case FileBody f -> {
        try (SeekableByteChannel file = Files.newByteChannel(f.path())) {
          file.position(f.offset());
          ByteBuffer content = ByteBuffer.allocate(f.length());
          while (content.hasRemaining() && file.read(content) >= 0) {}
          yield Arrays.copyOf(content.array(), content.position());
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
      case StreamBody s -> {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        try {
          s.writer().write(out);
        } catch (RuntimeException e) {
          throw e;
        } catch (Exception e) {
          throw new IllegalStateException("stream writer failed", e);
        }
        yield out.toByteArray();
      }
    };
  }

  /// The body as UTF-8 text.
  public String bodyText() {
    return new String(bodyBytes(), StandardCharsets.UTF_8);
  }
}
