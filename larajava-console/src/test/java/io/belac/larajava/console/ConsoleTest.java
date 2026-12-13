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

/// A named command is the only one whose annotations picocli reads; these check that the list of
/// commands, aliases and unknown names still see all of them.
class ConsoleTest {

  @Test
  void noCommandListsEveryCommand() {
    try (Application app = app()) {
      StringWriter out = new StringWriter();
      int code = Console.of(app).out(new PrintWriter(out, true)).run();

      assertThat(code).isZero();
      assertThat(out.toString())
          .contains("serve")
          .contains("route:list")
          .contains("queue:work")
          .contains("make:model");
    }
  }

  @Test
  void aNamedCommandRunsWithoutTheOthers() {
    try (Application app = app()) {
      StringWriter out = new StringWriter();
      int code = Console.of(app).out(new PrintWriter(out, true)).run("route:list");

      assertThat(code).isZero();
      assertThat(out.toString()).doesNotContain("make:model");
    }
  }

  @Test
  void anAliasStillFindsItsCommand(@TempDir Path dir) {
    try (Application app = app()) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      int code = Console.of(app)
          .projectRoot(dir)
          .basePackage("app")
          .out(new PrintWriter(out, true))
          .err(new PrintWriter(err, true))
          .run("make:mailable", "WelcomeMail");

      assertThat(err.toString()).isEmpty();
      assertThat(code).isZero();
      assertThat(Files.exists(dir.resolve("src/main/java/app/mail/WelcomeMail.java"))).isTrue();
    }
  }

  @Test
  void anUnknownCommandFailsAndNamesTheOnesThatExist() {
    try (Application app = app()) {
      StringWriter err = new StringWriter();
      int code = Console.of(app).err(new PrintWriter(err, true)).run("serv");

      assertThat(code).isEqualTo(2);
      assertThat(err.toString()).contains("serve");
    }
  }

  private static Application app() {
    return Application.configure(Env.of(Map.of("APP_NAME", "Demo"))).build();
  }
}
