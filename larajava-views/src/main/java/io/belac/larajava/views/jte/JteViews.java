package io.belac.larajava.views.jte;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.view.ViewRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Boot helpers for configuring a JTE-backed [ViewRegistry] on `ApplicationBuilder`.
public final class JteViews {

  private Path root = Path.of("resources/views");
  private @Nullable Path classDirectory;
  private boolean precompiled;
  private boolean precompiledClasspath;
  private final Map<String, Path> namespaces = new LinkedHashMap<>();
  private final Map<String, Object> shared = new LinkedHashMap<>();

  private JteViews() {}

  public static JteViews builder() {
    return new JteViews();
  }

  public static Function<BootContext, ViewRegistry> directory(Path viewsDir) {
    return builder().root(viewsDir).boot();
  }

  /// Boots a [ViewRegistry] from precompiled JTE classes in `classDir` (no runtime `javac`).
  public static Function<BootContext, ViewRegistry> precompiled(Path classDir) {
    return builder().classDirectory(classDir).precompiled(true).boot();
  }

  /// Boots a [ViewRegistry] from precompiled JTE classes bundled on the classpath (suitable for
  /// fat JARs, AOT caches, and GraalVM native images).
  public static Function<BootContext, ViewRegistry> precompiledFromClasspath() {
    return builder().precompiledClasspath(true).boot();
  }

  public JteViews precompiled(boolean enabled) {
    this.precompiled = enabled;
    return this;
  }

  public JteViews precompiledClasspath(boolean enabled) {
    this.precompiledClasspath = enabled;
    return this;
  }

  public JteViews root(Path viewsDir) {
    this.root = viewsDir;
    return this;
  }

  public JteViews classDirectory(Path dir) {
    this.classDirectory = dir;
    return this;
  }

  public JteViews namespace(String name, Path dir) {
    this.namespaces.put(name, dir);
    return this;
  }

  public JteViews share(String key, Object value) {
    this.shared.put(key, value);
    return this;
  }

  public Function<BootContext, ViewRegistry> boot() {
    Path viewsRoot = this.root;
    Path classes = this.classDirectory;
    boolean usePrecompiled = this.precompiled;
    boolean useClasspath = this.precompiledClasspath;
    Map<String, Path> ns = Map.copyOf(this.namespaces);
    Map<String, Object> globalShared = Map.copyOf(this.shared);
    return ctx -> {
      JteViewEngine engine;
      boolean envPrecompiled = ctx.config().bool("view.precompiled", false);
      if (useClasspath || (envPrecompiled && classes == null)) {
        engine = JteViewEngine.precompiledFromClasspath();
      } else if (usePrecompiled || envPrecompiled) {
        if (classes == null) {
          throw new IllegalStateException(
              "precompiled JTE views require classDirectory(Path) or precompiledFromClasspath()");
        }
        engine = JteViewEngine.precompiled(classes);
      } else {
        Path targetClasses = classes;
        if (targetClasses == null) {
          try {
            targetClasses = Files.createTempDirectory("larajava-jte-");
          } catch (IOException e) {
            throw new UncheckedIOException("failed to create JTE class directory", e);
          }
        }
        engine =
            JteViewEngine.fromDirectory(viewsRoot, ns, targetClasses, ctx.config().debug());
      }
      ViewRegistry registry = ViewRegistry.of(engine);
      globalShared.forEach(registry::share);
      return registry;
    };
  }
}
