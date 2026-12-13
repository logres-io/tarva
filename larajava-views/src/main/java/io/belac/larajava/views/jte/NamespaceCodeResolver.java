package io.belac.larajava.views.jte;

import gg.jte.CodeResolver;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// JTE [CodeResolver] supporting a primary views directory plus package namespaces (`vendor/<ns>/`
/// override checked before each namespace's own directory).
final class NamespaceCodeResolver implements CodeResolver {

  private final Path root;
  private final Map<String, Path> namespaces;

  NamespaceCodeResolver(Path root, Map<String, Path> namespaces) {
    this.root = root;
    this.namespaces = Map.copyOf(new LinkedHashMap<>(namespaces));
  }

  @Override
  public @Nullable String resolve(String name) {
    Path file = locate(name);
    if (file == null) {
      return null;
    }
    try {
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("failed to read template " + name, e);
    }
  }

  @Override
  public long getLastModified(String name) {
    Path file = locate(name);
    if (file == null) {
      return 0L;
    }
    try {
      return Files.getLastModifiedTime(file).toMillis();
    } catch (IOException e) {
      return 0L;
    }
  }

  @Override
  public boolean exists(String name) {
    return locate(name) != null;
  }

  @Override
  public List<String> resolveAllTemplateNames() {
    Set<String> names = new LinkedHashSet<>();
    collectJteFiles(root, "", names);
    for (Map.Entry<String, Path> entry : namespaces.entrySet()) {
      collectJteFiles(entry.getValue(), "_ns/" + entry.getKey() + "/", names);
    }
    return new ArrayList<>(names);
  }

  private static void collectJteFiles(Path base, String prefix, Set<String> out) {
    if (!Files.isDirectory(base)) {
      return;
    }
    try (Stream<Path> stream = Files.walk(base)) {
      stream
          .filter(Files::isRegularFile)
          .forEach(
              file -> {
                String rel = base.relativize(file).toString().replace('\\', '/');
                if (rel.endsWith(".jte")) {
                  out.add(prefix + rel);
                }
              });
    } catch (IOException e) {
      throw new UncheckedIOException("failed to scan templates in " + base, e);
    }
  }

  private @Nullable Path locate(String templatePath) {
    // Namespaced paths are rewritten by JteViewEngine as "_ns/<namespace>/<rel>.jte".
    if (templatePath.startsWith("_ns/")) {
      int slash = templatePath.indexOf('/', 4);
      if (slash > 4) {
        String ns = templatePath.substring(4, slash);
        String rel = templatePath.substring(slash + 1);
        Path override = safeResolve(root.resolve("vendor").resolve(ns), rel);
        if (override != null && Files.isRegularFile(override)) {
          return override;
        }
        Path nsRoot = namespaces.get(ns);
        if (nsRoot != null) {
          Path pkg = safeResolve(nsRoot, rel);
          if (pkg != null && Files.isRegularFile(pkg)) {
            return pkg;
          }
        }
      }
      return null;
    }
    Path direct = safeResolve(root, templatePath);
    return direct != null && Files.isRegularFile(direct) ? direct : null;
  }

  private static @Nullable Path safeResolve(Path base, String rel) {
    Path normalizedBase = base.toAbsolutePath().normalize();
    Path resolved = normalizedBase.resolve(rel).normalize();
    return resolved.startsWith(normalizedBase) ? resolved : null;
  }
}
