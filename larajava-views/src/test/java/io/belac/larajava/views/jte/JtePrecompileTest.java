package io.belac.larajava.views.jte;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.view.ViewRegistry;
import io.belac.larajava.view.Views;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class JtePrecompileTest {

  @Test
  void precompiledTemplatesRenderWithoutSourceFiles(@TempDir Path dir) throws Exception {
    Path srcViews = dir.resolve("src-views");
    Path outClasses = dir.resolve("compiled-views");
    Files.createDirectories(srcViews);
    Files.writeString(
        srcViews.resolve("greeting.jte"),
        "@param String name\n<h1>Hello, ${name}!</h1>");

    // Precompile at build time
    JteViewEngine.precompile(srcViews, Map.of(), outClasses);

    // Delete original .jte source to prove runtime needs neither source nor javac!
    Files.delete(srcViews.resolve("greeting.jte"));

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "production")))
            .withServices(ViewRegistry.KEY, JteViews.precompiled(outClasses))
            .build()) {
      AtomicReference<String> html = new AtomicReference<>();
      app.run(() -> html.set(Views.make("greeting").with("name", "Larajava").render().value()));
      assertThat(html.get().strip()).isEqualTo("<h1>Hello, Larajava!</h1>");
    }
  }
}
