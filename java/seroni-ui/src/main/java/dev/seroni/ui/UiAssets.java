package dev.seroni.ui;

import dev.seroni.http.HttpException;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.routing.Router;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// Serves the full Seroni UI kit static assets from the jar under `/seroni-ui/`: `kit.css`,
/// `datastar.js` (1.0.5), `lucide-sprite.svg`, islands (`fc-code-editor.js`, `fc-diagram.js`,
/// `mermaid.min.js`), third-party license notices, plus custom app assets added via [#withFile].
public final class UiAssets {

  public static final String PREFIX = "/seroni-ui/";

  public static final String DATASTAR_SHA256 =
      "7380e0344b7f937d80ad70ededa1c28578173157ee4748be1850991491d911fd";
  public static final String MERMAID_SHA256 =
      "336df803d87a38b70a01e736e666c8f7601d2ce42f5e47c8fafe5d721074b9a3";
  public static final String CODE_EDITOR_SHA256 =
      "409b5b50e1544b21cbc07b7d5a9bd36c8ac9fe2e5cbd29cf904b683278b49367";
  public static final String DIAGRAM_SHA256 =
      "a2e44d19efabcc50964f8fbaeb7da7d43e3c553864e3bb94ba185c75ca23945c";

  private static final String JS = "text/javascript; charset=utf-8";
  private static final String TEXT = "text/plain; charset=utf-8";
  private static final Pattern SYMBOL = Pattern.compile("<symbol id=\"i-([a-z0-9-]+)\"");

  private static final Map<String, String> TYPES =
      Map.ofEntries(
          Map.entry("kit.css", "text/css; charset=utf-8"),
          Map.entry("datastar.js", JS),
          Map.entry("lucide-sprite.svg", "image/svg+xml"),
          Map.entry("fc-code-editor.js", JS),
          Map.entry("fc-diagram.js", JS),
          Map.entry("mermaid.min.js", JS),
          Map.entry("LICENSE-datastar.md", TEXT),
          Map.entry("LICENSE-lucide.txt", TEXT),
          Map.entry("LICENSE-mermaid.md", TEXT),
          Map.entry("LICENSE-codemirror.md", TEXT),
          Map.entry("KIT-THIRD-PARTY-NOTICES.md", TEXT));

  private static final UiAssets BUNDLED = new UiAssets();

  private final Map<String, UiAssetFile> files = new LinkedHashMap<>();
  private final Set<String> icons = new HashSet<>();

  private UiAssets() {
    for (Map.Entry<String, String> e : TYPES.entrySet()) {
      files.put(e.getKey(), load(e.getKey(), e.getValue()));
    }
    UiAssetFile sprite = files.get("lucide-sprite.svg");
    if (sprite != null) {
      Matcher m = SYMBOL.matcher(new String(sprite.bytes(), StandardCharsets.UTF_8));
      while (m.find()) {
        icons.add(m.group(1));
      }
    }
  }

  private UiAssets(UiAssets base, String name, UiAssetFile added) {
    files.putAll(base.files);
    files.put(name, added);
    icons.addAll(base.icons);
  }

  /// Returns the shared bundled UI assets loaded once from the classpath.
  public static UiAssets bundled() {
    return BUNDLED;
  }

  /// Whether the bundled Lucide icon sprite contains `i-<name>`.
  public boolean hasIcon(String name) {
    return icons.contains(name);
  }

  /// Returns a copy with an application asset (for example `app-theme.css`) added and hashed.
  public UiAssets withFile(String name, byte[] bytes) {
    if (name.isEmpty()
        || name.contains("/")
        || name.contains("\\")
        || name.equals(".")
        || name.equals("..")) {
      throw new IllegalArgumentException("an added file name must be a plain file name: " + name);
    }
    if (files.containsKey(name)) {
      throw new IllegalArgumentException(
          "added file " + name + " has the name of a file that is already served");
    }
    return new UiAssets(this, name, toFile(bytes.clone(), typeOf(name)));
  }

  /// Every served asset filename.
  public List<String> names() {
    return List.copyOf(files.keySet());
  }

  /// The cache-busted URL for a served asset (e.g. `/seroni-ui/kit.css?v=...`).
  public String url(String name) {
    UiAssetFile f = files.get(name);
    if (f == null) {
      throw new IllegalArgumentException("unknown UI asset: " + name + " (have: " + files.keySet() + ")");
    }
    return PREFIX + name + "?v=" + f.version();
  }

  /// Copy of an asset's raw bytes, or `null` if unknown.
  byte @Nullable [] content(String name) {
    UiAssetFile f = files.get(name);
    return f == null ? null : f.bytes().clone();
  }

  /// Registers `GET /seroni-ui/{file}` on `router`.
  public void routes(Router router) {
    router.get("/seroni-ui/{file}", this::serve);
  }

  private Response serve(Request request) {
    String name = request.param("file");
    UiAssetFile f = files.get(name);
    if (f == null) {
      throw HttpException.notFound();
    }
    String cache = f.version().equals(request.query("v"))
        ? "public, max-age=31536000, immutable"
        : "public, max-age=300";
    if (matchesEtag(request.header("If-None-Match"), f.etag())) {
      return Response.status(304)
          .withHeader("ETag", f.etag())
          .withHeader("Cache-Control", cache);
    }
    return Response.bytes(200, f.bytes(), f.contentType())
        .withHeader("ETag", f.etag())
        .withHeader("Cache-Control", cache)
        .withHeader("X-Content-Type-Options", "nosniff");
  }

  private static UiAssetFile load(String name, String contentType) {
    String path = "/seroni-ui/" + name;
    try (InputStream in = UiAssets.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalStateException("missing bundled seroni-ui resource: " + path);
      }
      return toFile(in.readAllBytes(), contentType);
    } catch (IOException e) {
      throw new UncheckedIOException("failed loading " + path, e);
    }
  }

  private static UiAssetFile toFile(byte[] bytes, String contentType) {
    try {
      String hex = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      return new UiAssetFile(bytes, contentType, "\"" + hex.substring(0, 32) + "\"", hex.substring(0, 12));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static String typeOf(String name) {
    int dot = name.lastIndexOf('.');
    return switch (dot < 0 ? "" : name.substring(dot)) {
      case ".css" -> "text/css; charset=utf-8";
      case ".js" -> JS;
      case ".svg" -> "image/svg+xml";
      case ".md", ".txt" -> TEXT;
      default -> "application/octet-stream";
    };
  }

  static boolean matchesEtag(@Nullable String header, String etag) {
    if (header == null) {
      return false;
    }
    for (String part : header.split(",")) {
      String t = part.strip();
      if (t.equals("*") || t.equals(etag) || t.equals("W/" + etag)) {
        return true;
      }
    }
    return false;
  }
}
