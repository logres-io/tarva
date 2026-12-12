package io.belac.larajava.console;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Resolves project root, base Java package, and clock for `make:*` Artisan commands.
final class GeneratorContext {

  private final InstantSource clock;
  private @Nullable Path projectRoot;
  private @Nullable String basePackage;

  GeneratorContext(InstantSource clock) {
    this.clock = clock;
  }

  void setProjectRoot(Path projectRoot) {
    this.projectRoot = projectRoot.toAbsolutePath().normalize();
  }

  void setBasePackage(String basePackage) {
    this.basePackage = basePackage;
  }

  InstantSource clock() {
    return clock;
  }

  Path projectRoot() {
    return projectRoot != null ? projectRoot : Path.of("").toAbsolutePath().normalize();
  }

  /// Returns the configured base package, or auto-detects it from `src/main/java/**/Main.java`
  /// (falling back to `"app"`).
  String basePackage() {
    if (basePackage != null && !basePackage.isBlank()) {
      return basePackage;
    }
    Path srcMain = projectRoot().resolve("src/main/java");
    if (Files.isDirectory(srcMain)) {
      String detected = detectBasePackage(srcMain);
      if (detected != null) {
        return detected;
      }
    }
    return "app";
  }

  private static @Nullable String detectBasePackage(Path srcMain) {
    try (Stream<Path> walk = Files.walk(srcMain, 8)) {
      List<Path> mains = walk
          .filter(Files::isRegularFile)
          .filter(p -> p.getFileName().toString().equals("Main.java"))
          .sorted()
          .toList();
      for (Path mainFile : mains) {
        String pkg = readPackageDeclaration(mainFile);
        if (pkg != null) {
          return pkg;
        }
      }
    } catch (IOException ignored) {
      // Fall back to default "app" if directory walk fails.
    }
    return null;
  }

  private static @Nullable String readPackageDeclaration(Path file) {
    try {
      for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
        String trimmed = line.strip();
        if (trimmed.startsWith("package ") && trimmed.endsWith(";")) {
          return trimmed.substring("package ".length(), trimmed.length() - 1).strip();
        }
      }
    } catch (IOException ignored) {
      return null;
    }
    return null;
  }
}
