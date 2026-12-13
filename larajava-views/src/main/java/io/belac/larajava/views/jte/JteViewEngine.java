package io.belac.larajava.views.jte;

import gg.jte.ContentType;
import gg.jte.TemplateEngine;
import gg.jte.TemplateException;
import gg.jte.output.StringOutput;
import io.belac.larajava.view.Html;
import io.belac.larajava.view.ViewEngine;
import io.belac.larajava.view.ViewException;
import io.belac.larajava.view.ViewHelpers;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// [ViewEngine] powered by JTE (`ContentType.Html`, contextual auto-escaping).
///
/// Supports dot-notation (`admin.profile` -> `admin/profile.jte`), package namespaces
/// (`billing::invoice` -> `vendor/billing/invoice.jte` override or namespace root), and fragments
/// (`posts.create#form` -> `posts/create__form.jte`).
public final class JteViewEngine implements ViewEngine {

  private final TemplateEngine engine;
  private final @Nullable NamespaceCodeResolver resolver;

  private JteViewEngine(TemplateEngine engine, @Nullable NamespaceCodeResolver resolver) {
    this.engine = engine;
    this.resolver = resolver;
  }

  /// Creates a JTE engine compiling `.jte` templates from `root` (with optional package namespaces).
  public static JteViewEngine fromDirectory(
      Path root, Map<String, Path> namespaces, Path classDirectory, boolean hotReload) {
    NamespaceCodeResolver resolver = new NamespaceCodeResolver(root, namespaces);
    TemplateEngine engine = TemplateEngine.create(resolver, classDirectory, ContentType.Html);
    if (!hotReload) {
      engine.setBinaryStaticContent(false);
    }
    return new JteViewEngine(engine, resolver);
  }

  /// Creates a JTE engine backed by precompiled template classes (production mode).
  public static JteViewEngine precompiled(Path classDirectory) {
    TemplateEngine engine = TemplateEngine.createPrecompiled(classDirectory, ContentType.Html);
    return new JteViewEngine(engine, null);
  }

  /// Creates a JTE engine backed by precompiled template classes on the classpath.
  public static JteViewEngine precompiledFromClasspath() {
    TemplateEngine engine = TemplateEngine.createPrecompiled(ContentType.Html);
    return new JteViewEngine(engine, null);
  }

  /// Precompiles all `.jte` templates under `sourceRoot` (and optional `namespaces`) into
  /// `targetClassDirectory` at build time so production and native-image runs need no runtime
  /// compiler.
  public static void precompile(
      Path sourceRoot, Map<String, Path> namespaces, Path targetClassDirectory) {
    NamespaceCodeResolver resolver = new NamespaceCodeResolver(sourceRoot, namespaces);
    TemplateEngine compiler =
        TemplateEngine.create(
            resolver,
            targetClassDirectory,
            ContentType.Html,
            null,
            gg.jte.runtime.Constants.PACKAGE_NAME_PRECOMPILED);
    compiler.setBinaryStaticContent(true);
    compiler.precompileAll();
  }

  @Override
  public boolean exists(String name) {
    String path = toTemplatePath(name);
    if (resolver != null) {
      return resolver.exists(path);
    }
    return engine.hasTemplate(path);
  }

  @Override
  public String render(String name, Map<String, @Nullable Object> params) {
    String path = toTemplatePath(name);
    Map<String, Object> adapted = new LinkedHashMap<>(params.size());
    for (Map.Entry<String, @Nullable Object> e : params.entrySet()) {
      Object v = e.getValue();
      if (v instanceof Html html) {
        adapted.put(e.getKey(), JteHtmlContent.of(html));
      } else if (v instanceof ViewHelpers helpers) {
        adapted.put(e.getKey(), new JteHelpers(helpers));
      } else if (v != null) {
        adapted.put(e.getKey(), v);
      } else {
        adapted.put(e.getKey(), null);
      }
    }
    StringOutput output = new StringOutput();
    try {
      engine.render(path, adapted, output);
    } catch (TemplateException e) {
      throw new ViewException("failed to render view '" + name + "': " + e.getMessage(), e);
    }
    return output.toString();
  }

  /// Converts `"admin.profile"`, `"billing::invoice"`, or `"posts.create#form"` to a JTE path.
  static String toTemplatePath(String name) {
    String base = name;
    String fragment = null;
    int hash = base.indexOf('#');
    if (hash >= 0) {
      fragment = base.substring(hash + 1);
      base = base.substring(0, hash);
    }
    String namespace = null;
    int sep = base.indexOf("::");
    if (sep >= 0) {
      namespace = base.substring(0, sep);
      base = base.substring(sep + 2);
    }
    String rel = base.replace('.', '/');
    if (fragment != null && !fragment.isEmpty()) {
      rel = rel + "__" + fragment;
    }
    if (!rel.endsWith(".jte")) {
      rel = rel + ".jte";
    }
    return namespace == null ? rel : "_ns/" + namespace + "/" + rel;
  }
}
