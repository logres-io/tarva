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
  private final Map<String, Path> namespaces = new LinkedHashMap<>();
  private final Map<String, Object> shared = new LinkedHashMap<>();

  private JteViews() {}

  public static JteViews builder() {
    return new JteViews();
  }

  public static Function<BootContext, ViewRegistry> directory(Path viewsDir) {
    return builder().root(viewsDir).boot();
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
    Map<String, Path> ns = Map.copyOf(this.namespaces);
    Map<String, Object> globalShared = Map.copyOf(this.shared);
    return ctx -> {
      Path targetClasses = classes;
      if (targetClasses == null) {
        try {
          targetClasses = Files.createTempDirectory("larajava-jte-");
        } catch (IOException e) {
          throw new UncheckedIOException("failed to create JTE class directory", e);
        }
      }
      JteViewEngine engine = JteViewEngine.fromDirectory(
          viewsRoot, ns, targetClasses, ctx.config().debug());
      ViewRegistry registry = ViewRegistry.of(engine);
      globalShared.forEach(registry::share);
      return registry;
    };
  }
}
