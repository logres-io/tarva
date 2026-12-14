package dev.seroni.views.jte;

import gg.jte.ContentType;
import gg.jte.TemplateEngine;
import gg.jte.resolve.DirectoryCodeResolver;
import gg.jte.runtime.Constants;
import java.nio.file.Path;

/// Build-time CLI entry point generating Java sources from `.jte` templates without invoking
/// `javac`, so Gradle compiles both hand-written and generated sources together.
public final class JteSourceGenerator {

  private JteSourceGenerator() {}

  public static void main(String[] args) {
    if (args.length < 2) {
      throw new IllegalArgumentException(
          "usage: JteSourceGenerator <sourceDir> <targetJavaDir> [packageName]");
    }
    Path sourceDir = Path.of(args[0]);
    Path targetDir = Path.of(args[1]);
    String pkg = args.length >= 3 ? args[2] : Constants.PACKAGE_NAME_PRECOMPILED;
    TemplateEngine engine =
        TemplateEngine.create(
            new DirectoryCodeResolver(sourceDir), targetDir, ContentType.Html, null, pkg);
    engine.setBinaryStaticContent(false);
    engine.generateAll();
  }
}
