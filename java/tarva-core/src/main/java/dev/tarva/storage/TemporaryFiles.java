package dev.tarva.storage;

import dev.tarva.foundation.Current;
import dev.tarva.http.Handler;
import dev.tarva.http.HttpException;
import dev.tarva.http.Method;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.http.UrlCodec;
import org.jspecify.annotations.Nullable;

/// Answers the temporary URLs of a [LocalDisk]: sends the file of a [LocalDisk#temporaryUrl], and
/// saves the body sent to a [LocalDisk#temporaryUploadUrl]. A signature that is wrong or too old
/// gets `403 Forbidden`; a request without one goes on to the routes.
///
/// ```java
/// .withMiddleware(m -> m.append(TemporaryFiles.of("local")))
/// ```
///
/// Add it to the global middleware, as here, and not to the `web` group, whose CSRF check refuses
/// the uploads.
public final class TemporaryFiles implements Middleware {

  private final String diskName;

  private TemporaryFiles(String diskName) {
    this.diskName = diskName;
  }

  /// Answers the temporary URLs of the disk registered as `diskName`.
  public static TemporaryFiles of(String diskName) {
    return new TemporaryFiles(diskName);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String expires = request.query("expires");
    String signature = request.query("signature");
    // A test's StorageFake may stand in for the disk; it has no files to send.
    if (expires == null
        || signature == null
        || !(Storage.disk(diskName) instanceof LocalDisk disk)
        || !request.path().startsWith(disk.urlPath() + "/")) {
      return next.handle(request);
    }
    String path = UrlCodec.decodeSegment(request.path().substring(disk.urlPath().length() + 1));
    boolean read = request.method() == Method.GET || request.method() == Method.HEAD;
    if (path == null
        || !(read || request.method() == Method.PUT)
        || !isValid(path, read ? "GET" : "PUT", expires, signature)) {
      throw new HttpException(403, "Invalid signature.");
    }
    if (read) {
      return send(request, disk, path);
    }
    disk.put(path, request.body());
    return Response.noContent();
  }

  private static boolean isValid(
      String path, String method, String expires, @Nullable String signature) {
    try {
      return LocalDisk.hasValidTemporaryUrl(
          path, method, Long.parseLong(expires), signature, Current.app().clock().instant());
    } catch (NumberFormatException | StorageException e) {
      return false;
    }
  }

  private static Response send(Request request, LocalDisk disk, String path) {
    String type = StoragePath.guessMimeType(path);
    Response response = Response.file(request, disk.locate(path), type)
        .withHeader("Cache-Control", "private, no-store")
        .withHeader("X-Content-Type-Options", "nosniff");
    // The file may come from a user, so a page or an SVG image must not run scripts as this site.
    // Other types keep out of it: a browser does not show a PDF with this policy.
    return type.startsWith("text/html") || type.contains("xml")
        ? response.withHeader(
            "Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
        : response;
  }
}
