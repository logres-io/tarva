package dev.seroni.datastar;

import dev.seroni.http.HttpException;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.routing.Router;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/// Serves the vendored Datastar 1.0.5 runtime (`datastar.js`) and license notice from the jar
/// under `/seroni-ui/`, with content-hashed `?v=` URLs, 1-year immutable caching, `ETag`, and
/// `304 Not Modified` handling.
public final class DatastarAssets {

  public static final String PREFIX = "/seroni-ui/";

  /// Pinned SHA-256 of vendored Datastar 1.0.5 (`datastar.js`).
  public static final String DATASTAR_SHA256 =
      "7380e0344b7f937d80ad70ededa1c28578173157ee4748be1850991491d911fd";

  private static final HexFormat HEX = HexFormat.of();

  private final Map<String, BundledAsset> files;

  private DatastarAssets(Map<String, BundledAsset> files) {
    this.files = Map.copyOf(files);
  }

  /// Loads the bundled Datastar runtime and license from classpath resources.
  public static DatastarAssets bundled() {
    Map<String, BundledAsset> loaded = new LinkedHashMap<>();
    loaded.put("datastar.js", loadResource("datastar.js", "text/javascript; charset=utf-8"));
    loaded.put("LICENSE-datastar.md", loadResource("LICENSE-datastar.md", "text/plain; charset=utf-8"));
    return new DatastarAssets(loaded);
  }

  /// Returns a copy with an additional application asset (e.g. `app.css`) served and hashed under
  /// [#PREFIX].
  public DatastarAssets withFile(String name, byte[] bytes) {
    if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
      throw new IllegalArgumentException("asset name must be a plain filename: " + name);
    }
    Map<String, BundledAsset> copy = new LinkedHashMap<>(files);
    copy.put(name, toAsset(bytes, contentTypeFor(name)));
    return new DatastarAssets(copy);
  }

  /// Returns the cache-busted URL for a bundled asset (e.g. `/seroni-ui/datastar.js?v=7380e0344b7f`).
  public String url(String name) {
    BundledAsset asset = files.get(name);
    if (asset == null) {
      throw new IllegalArgumentException("unknown Datastar UI asset: " + name);
    }
    return PREFIX + name + "?v=" + asset.version();
  }

  /// Returns the ready-to-embed `<script type="module" src="/seroni-ui/datastar.js?v=..."></script>` tag.
  public String scriptTag() {
    return "<script type=\"module\" src=\"" + url("datastar.js") + "\"></script>";
  }

  /// Registers `GET /seroni-ui/{file}` on `router`.
  public void routes(Router router) {
    router.get("/seroni-ui/{file}", this::serve);
  }

  private Response serve(Request request) {
    String name = request.param("file");
    BundledAsset asset = files.get(name);
    if (asset == null) {
      throw HttpException.notFound();
    }
    String ifNoneMatch = request.header("If-None-Match");
    if (ifNoneMatch != null && ifNoneMatch.strip().equals(asset.etag())) {
      return Response.status(304)
          .withHeader("ETag", asset.etag())
          .withHeader("Cache-Control", "public, max-age=31536000, immutable");
    }
    return Response.bytes(200, asset.bytes(), asset.contentType())
        .withHeader("ETag", asset.etag())
        .withHeader("Cache-Control", "public, max-age=31536000, immutable");
  }

  private static BundledAsset loadResource(String name, String contentType) {
    String path = "/seroni-ui/" + name;
    try (InputStream in = DatastarAssets.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalStateException("missing bundled resource: " + path);
      }
      return toAsset(in.readAllBytes(), contentType);
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading bundled resource: " + path, e);
    }
  }

  private static BundledAsset toAsset(byte[] bytes, String contentType) {
    String hash = sha256Hex(bytes);
    String version = hash.substring(0, 12);
    return new BundledAsset(bytes, contentType, "\"" + version + "\"", version);
  }

  public static String sha256Hex(byte[] bytes) {
    try {
      return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static String contentTypeFor(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".css")) return "text/css; charset=utf-8";
    if (lower.endsWith(".js")) return "text/javascript; charset=utf-8";
    if (lower.endsWith(".svg")) return "image/svg+xml";
    if (lower.endsWith(".md") || lower.endsWith(".txt")) return "text/plain; charset=utf-8";
    return "application/octet-stream";
  }
}
