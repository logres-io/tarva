package io.belac.larajava.console;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/// Writes generated Java source files under `src/main/java` or `src/test/java`, maintaining
/// `@NullMarked` `package-info.java` files and `Migrations.java` registration.
final class StubGenerator {

  private final GeneratorContext context;

  StubGenerator(GeneratorContext context) {
    this.context = context;
  }

  GeneratorContext context() {
    return context;
  }

  GeneratedFile writeMainSource(
      String packageName, String className, String source, boolean force) throws IOException {
    return writeSource("src/main/java", packageName, className, source, force);
  }

  GeneratedFile writeTestSource(
      String packageName, String className, String source, boolean force) throws IOException {
    return writeSource("src/test/java", packageName, className, source, force);
  }

  private GeneratedFile writeSource(
      String sourceRoot, String packageName, String className, String source, boolean force)
      throws IOException {
    Path dir = context.projectRoot().resolve(sourceRoot).resolve(packageName.replace('.', '/'));
    Path file = dir.resolve(className + ".java");
    if (Files.exists(file) && !force) {
      throw new IllegalStateException(
          "File already exists: " + relativePath(file) + " (pass --force to overwrite)");
    }
    Files.createDirectories(dir);
    boolean packageInfoCreated = ensurePackageInfo(dir, packageName);
    Files.writeString(file, source, StandardCharsets.UTF_8);
    return new GeneratedFile(file, packageInfoCreated);
  }

  private static boolean ensurePackageInfo(Path dir, String packageName) throws IOException {
    Path pkgInfo = dir.resolve("package-info.java");
    if (Files.exists(pkgInfo)) {
      return false;
    }
    String content =
        "@NullMarked\n"
            + "package " + packageName + ";\n\n"
            + "import org.jspecify.annotations.NullMarked;\n";
    Files.writeString(pkgInfo, content, StandardCharsets.UTF_8);
    return true;
  }

  /// Registers `Migration.of("<migrationId>", <className>::run)` in `Migrations.java` if that
  /// registry file exists in the migrations package. Returns `true` when updated.
  boolean registerMigration(String migrationsPackage, String migrationId, String className)
      throws IOException {
    Path migrationsFile = context.projectRoot()
        .resolve("src/main/java")
        .resolve(migrationsPackage.replace('.', '/'))
        .resolve("Migrations.java");
    if (!Files.exists(migrationsFile)) {
      return false;
    }
    String existing = Files.readString(migrationsFile, StandardCharsets.UTF_8);
    String entry = "Migration.of(\"" + migrationId + "\", " + className + "::run)";
    if (existing.contains(className + "::run")) {
      return false;
    }
    int listOfIdx = existing.indexOf("List.of(");
    if (listOfIdx < 0) {
      return false;
    }
    int closeIdx = findClosingParen(existing, listOfIdx + "List.of(".length() - 1);
    if (closeIdx < 0) {
      return false;
    }
    String inside = existing.substring(listOfIdx + "List.of(".length(), closeIdx);
    String updated;
    if (inside.isBlank()) {
      updated = existing.substring(0, listOfIdx + "List.of(".length())
          + "\n      " + entry
          + existing.substring(closeIdx);
    } else {
      int insertAt = closeIdx;
      while (insertAt > 0 && Character.isWhitespace(existing.charAt(insertAt - 1))) {
        insertAt--;
      }
      updated = existing.substring(0, insertAt)
          + ",\n      " + entry
          + existing.substring(closeIdx);
    }
    Files.writeString(migrationsFile, updated, StandardCharsets.UTF_8);
    return true;
  }

  private static int findClosingParen(String text, int openParenIndex) {
    int depth = 0;
    boolean inString = false;
    for (int i = openParenIndex; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
        inString = !inString;
      } else if (!inString) {
        if (c == '(') {
          depth++;
        } else if (c == ')') {
          depth--;
          if (depth == 0) {
            return i;
          }
        }
      }
    }
    return -1;
  }

  String relativePath(Path file) {
    Path root = context.projectRoot();
    if (file.startsWith(root)) {
      return root.relativize(file).toString();
    }
    return file.toString();
  }
}
