package dev.seroni.console;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DocsAndSkillsCommandTest {

  @Test
  void docsCommandListsSearchesShowsTopicsAndInstallsAgentSkill(@TempDir Path dir)
      throws Exception {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      StringWriter listOut = new StringWriter();
      int listCode =
          Console.of(app).projectRoot(dir).out(new PrintWriter(listOut)).run("docs");
      assertThat(listCode).isZero();
      assertThat(listOut.toString()).contains("routing", "models", "queues", "inertia");

      StringWriter searchOut = new StringWriter();
      int searchCode =
          Console.of(app)
              .projectRoot(dir)
              .out(new PrintWriter(searchOut))
              .run("docs", "--search", "argon2id");
      assertThat(searchCode).isZero();
      assertThat(searchOut.toString()).contains("observability");

      StringWriter showOut = new StringWriter();
      int showCode =
          Console.of(app).projectRoot(dir).out(new PrintWriter(showOut)).run("docs", "queues");
      assertThat(showCode).isZero();
      assertThat(showOut.toString()).contains("Workflows.register");

      StringWriter skillOut = new StringWriter();
      int skillCode =
          Console.of(app)
              .projectRoot(dir)
              .out(new PrintWriter(skillOut))
              .run("skills:install");
      assertThat(skillCode).isZero();
      Path installed = dir.resolve(".agents/skills/seroni/SKILL.md");
      assertThat(installed).exists();
      assertThat(Files.readString(installed)).contains("name: seroni").contains("ScopedValue");
    }
  }
}
