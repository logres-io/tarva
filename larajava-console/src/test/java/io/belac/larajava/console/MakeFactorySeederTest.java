package io.belac.larajava.console;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class MakeFactorySeederTest {

  @Test
  void generatesFactoryAndSeederStubs(@TempDir Path dir) throws Exception {
    try (Application app = Application.configure(Env.of(Map.of())).build()) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      Console console = Console.of(app)
          .projectRoot(dir)
          .basePackage("app")
          .out(new PrintWriter(out))
          .err(new PrintWriter(err));

      assertThat(console.run("make:factory", "PostFactory")).isZero();
      Path factoryPath = dir.resolve("src/main/java/app/database/factories/PostFactory.java");
      assertThat(Files.readString(factoryPath))
          .contains("public final class PostFactory extends Factory<Post>")
          .contains("import app.models.Post;");

      assertThat(console.run("make:seeder", "DatabaseSeeder")).isZero();
      Path seederPath = dir.resolve("src/main/java/app/database/seeders/DatabaseSeeder.java");
      assertThat(Files.readString(seederPath))
          .contains("public final class DatabaseSeeder implements Seeder");
    }
  }
}
