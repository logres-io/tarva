package io.belac.larajava.vite;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.view.Html;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/// Renders the `<script>` and `<link>` tags that load assets from a Vite build, or from Vite's
/// development server while it runs:
///
/// ```java
/// Html tags = Vite.current().tags("resources/css/app.css", "resources/js/app.tsx");
/// ```
///
/// Production tags come from the build manifest at `public/build/.vite/manifest.json` or
/// `public/build/manifest.json`. While the development server runs it writes its URL to
/// `public/hot`, and [#tags] loads the entry points straight from that server. This class does
/// not compile assets or start the server.
public final class Vite {

  /// Bind this to use another public directory: `withServices(Vite.KEY, ctx -> Vite.of(dir))`.
  public static final ServiceKey<Vite> KEY = ServiceKey.create("vite");

  private static final String NONCE_ATTR = "larajava.vite.csp_nonce";
  private static final Vite DEFAULT = of(Path.of("public"));
  private static final List<String> STYLES =
      List.of(".css", ".scss", ".sass", ".less", ".styl", ".pcss");

  private final Path publicDir;
  private final String buildDir;
  private final Path hotFile;
  private final boolean cache;

  private final ReentrantLock lock = new ReentrantLock();
  private boolean hotRead;
  private @Nullable String hotUrl;
  private @Nullable ViteManifest loaded;
  private @Nullable ViteException failed;

  private Vite(Path publicDir, String buildDir, Path hotFile, boolean cache) {
    this.publicDir = publicDir;
    this.buildDir = trimSlashes(buildDir);
    this.hotFile = hotFile;
    this.cache = cache;
  }

  /// For `publicDir`, expecting the build in `publicDir/build` and the development server's hot
  /// file at `publicDir/hot`. Nothing is cached: the hot file is read on every call and the
  /// manifest again whenever it changes.
  public static Vite of(Path publicDir) {
    return new Vite(publicDir, "build", publicDir.resolve("hot"), false);
  }

  /// The application's own: its public directory (`APP_PUBLIC_DIR`, or `public`), cached
  /// outside debug mode. Every application gets one unless it binds [#KEY] itself.
  public static Vite boot(BootContext ctx) {
    return of(Application.publicPath(ctx.config())).withCache(!ctx.config().debug());
  }

  /// The application's Vite, or one for `public/` under the working directory when no
  /// application is in scope.
  public static Vite current() {
    return KEY.isBound() ? KEY.get() : DEFAULT;
  }

  /// The build directory inside the public directory, matching Vite's `build.outDir`. Empty
  /// when the built files sit in the public directory itself.
  public Vite withBuildDir(String dir) {
    return new Vite(publicDir, dir, hotFile, cache);
  }

  public Vite withHotFile(Path file) {
    return new Vite(publicDir, buildDir, file, cache);
  }

  /// Keeps the first hot-file lookup and manifest read for the life of the process. Right for
  /// production, where neither changes while the application runs.
  public Vite withCache(boolean enabled) {
    return new Vite(publicDir, buildDir, hotFile, enabled);
  }

  public Path publicDir() {
    return publicDir;
  }

  /// Sets the nonce that [#tags] and [#reactRefresh] put on every tag for this request, to be
  /// allowed in the `Content-Security-Policy` header.
  public static void withCspNonce(String nonce) {
    Current.setAttribute(NONCE_ATTR, nonce);
  }

  /// The nonce set by [#withCspNonce] for this request, or an empty string.
  public static String cspNonce() {
    return Current.attribute(NONCE_ATTR) instanceof String nonce ? nonce : "";
  }

  /// The development server's base URL, or null when it is not running.
  public @Nullable String hotUrl() {
    if (!cache) {
      return readHot();
    }
    lock.lock();
    try {
      if (!hotRead) {
        hotUrl = readHot();
        hotRead = true;
      }
      return hotUrl;
    } finally {
      lock.unlock();
    }
  }

  /// The tags that load the given entry points, such as `resources/js/app.tsx`, with their
  /// stylesheets and the modules they import preloaded.
  public Html tags(String... entries) {
    String nonce = cspNonce();
    StringBuilder out = new StringBuilder(256);
    String hot = hotUrl();
    if (hot != null) {
      script(out, hot + "/@vite/client", "", nonce);
      for (String entry : entries) {
        out.append('\n');
        if (isStyle(entry)) {
          stylesheet(out, hot + "/" + entry, "", nonce);
        } else {
          script(out, hot + "/" + entry, "", nonce);
        }
      }
      return Html.raw(out.toString());
    }

    ViteManifest manifest = load();
    List<String> stylesheets = new ArrayList<>();
    List<String> preloads = new ArrayList<>();
    List<String> scripts = new ArrayList<>();
    for (String entry : entries) {
      ViteChunk chunk = manifest.chunks().get(entry);
      if (chunk == null) {
        throw new ViteException(
            entry + " isn't in the manifest " + manifest.path()
                + ": add it to the plugin's input and build again");
      }
      collect(manifest, entry, new HashSet<>(), stylesheets, preloads);
      addUnique(isStyle(chunk.file()) ? stylesheets : scripts, chunk.file());
    }
    for (String file : stylesheets) {
      separate(out);
      stylesheet(out, url(file), manifest.integrity(file), nonce);
    }
    for (String file : preloads) {
      if (!scripts.contains(file)) {
        separate(out);
        out.append("<link rel=\"modulepreload\" href=\"").append(Html.escape(url(file))).append('"');
        attributes(out, manifest.integrity(file), nonce);
        out.append('>');
      }
    }
    for (String file : scripts) {
      separate(out);
      script(out, url(file), manifest.integrity(file), nonce);
    }
    return Html.raw(out.toString());
  }

  /// The module script that turns on React Fast Refresh while the development server runs,
  /// and nothing in production. Put it before [#tags].
  public Html reactRefresh() {
    String hot = hotUrl();
    if (hot == null) {
      return Html.EMPTY;
    }
    StringBuilder out = new StringBuilder(320).append("<script type=\"module\"");
    attributes(out, "", cspNonce());
    out.append(">\nimport RefreshRuntime from '").append(Html.escape(hot)).append("/@react-refresh'\n")
        .append("RefreshRuntime.injectIntoGlobalHook(window)\n")
        .append("window.$RefreshReg$ = () => {}\n")
        .append("window.$RefreshSig$ = () => (type) => type\n")
        .append("window.__vite_plugin_react_preamble_installed__ = true\n")
        .append("</script>");
    return Html.raw(out.toString());
  }

  /// The public URL of an asset Vite processed, such as `resources/images/logo.png`.
  public String asset(String path) {
    String key = path.startsWith("/") ? path.substring(1) : path;
    String hot = hotUrl();
    if (hot != null) {
      return hot + "/" + key;
    }
    ViteManifest manifest = load();
    ViteChunk chunk = manifest.chunks().get(key);
    if (chunk == null) {
      throw new ViteException(
          key + " isn't in the manifest " + manifest.path()
              + ": add it to the plugin's assets and build again");
    }
    return url(chunk.file());
  }

  /// A hash of the build manifest, which changes whenever a build changes any asset. It is the
  /// default Inertia asset version.
  public String manifestHash() {
    return load().hash();
  }

  /// [#manifestHash], or an empty string when there is no build to read, as while the
  /// development server serves the assets.
  public String version() {
    try {
      return load().hash();
    } catch (ViteException e) {
      return "";
    }
  }

  private ViteManifest load() {
    lock.lock();
    try {
      ViteManifest current = loaded;
      if (cache) {
        if (current != null) {
          return current;
        }
        // A build that was missing at the first look stays missing until the next start.
        ViteException failure = failed;
        if (failure != null) {
          throw failure;
        }
      }
      Path path = manifestPath();
      if (current != null && current.isCurrent(path)) {
        return current;
      }
      try {
        ViteManifest read = ViteManifest.read(path);
        loaded = read;
        return read;
      } catch (ViteException e) {
        failed = e;
        throw e;
      }
    } finally {
      lock.unlock();
    }
  }

  /// `.vite/manifest.json` in the build directory, or `manifest.json` there when only that one
  /// exists.
  private Path manifestPath() {
    Path build = buildDir.isEmpty() ? publicDir : publicDir.resolve(buildDir);
    Path current = build.resolve(".vite").resolve("manifest.json");
    Path plugin = build.resolve("manifest.json");
    return !Files.exists(current) && Files.exists(plugin) ? plugin : current;
  }

  private @Nullable String readHot() {
    try {
      String url = Files.readString(hotFile, StandardCharsets.UTF_8).strip();
      while (url.endsWith("/")) {
        url = url.substring(0, url.length() - 1);
      }
      return url;
    } catch (IOException e) {
      return null;
    }
  }

  /// Gathers the stylesheets and modules that `key` imports. Imported stylesheets come first
  /// at every depth, so a chunk's own styles win the cascade.
  private static void collect(
      ViteManifest manifest, String key, Set<String> visited, List<String> stylesheets, List<String> preloads) {
    if (!visited.add(key)) {
      return;
    }
    ViteChunk chunk = manifest.chunks().get(key);
    if (chunk == null) {
      return;
    }
    for (String imported : chunk.imports()) {
      ViteChunk dependency = manifest.chunks().get(imported);
      if (dependency != null) {
        addUnique(preloads, dependency.file());
      }
      collect(manifest, imported, visited, stylesheets, preloads);
    }
    for (String css : chunk.css()) {
      addUnique(stylesheets, css);
    }
  }

  // An empty build directory must not make //file, which browsers read as another host.
  private String url(String file) {
    return buildDir.isEmpty() ? "/" + file : "/" + buildDir + "/" + file;
  }

  private static boolean isStyle(String path) {
    for (String extension : STYLES) {
      if (path.endsWith(extension)) {
        return true;
      }
    }
    return false;
  }

  private static void addUnique(List<String> items, String item) {
    if (!items.contains(item)) {
      items.add(item);
    }
  }

  private static void separate(StringBuilder out) {
    if (!out.isEmpty()) {
      out.append('\n');
    }
  }

  private static void script(StringBuilder out, String src, String integrity, String nonce) {
    out.append("<script type=\"module\" src=\"").append(Html.escape(src)).append('"');
    attributes(out, integrity, nonce);
    out.append("></script>");
  }

  private static void stylesheet(StringBuilder out, String href, String integrity, String nonce) {
    out.append("<link rel=\"stylesheet\" href=\"").append(Html.escape(href)).append('"');
    attributes(out, integrity, nonce);
    out.append('>');
  }

  private static void attributes(StringBuilder out, String integrity, String nonce) {
    if (!integrity.isEmpty()) {
      out.append(" integrity=\"").append(Html.escape(integrity)).append('"');
    }
    if (!nonce.isEmpty()) {
      out.append(" nonce=\"").append(Html.escape(nonce)).append('"');
    }
  }

  private static String trimSlashes(String dir) {
    int start = 0;
    int end = dir.length();
    while (start < end && dir.charAt(start) == '/') {
      start++;
    }
    while (end > start && dir.charAt(end - 1) == '/') {
      end--;
    }
    return dir.substring(start, end);
  }
}
