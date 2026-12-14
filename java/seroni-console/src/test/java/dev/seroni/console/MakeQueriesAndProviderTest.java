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

final class MakeQueriesAndProviderTest {

  @Test
  void generatesSqlQueriesAndServiceProviderStubs(@TempDir Path dir) throws Exception {
    try (Application app = Application.configure(Env.of(Map.of("APP_NAME", "Demo"))).build()) {
      StringWriter out = new StringWriter();
      int c1 = Console.of(app)
          .projectRoot(dir)
          .basePackage("app")
          .out(new PrintWriter(out, true))
          .run("make:queries", "ReportQueries");
      assertThat(c1).isZero();
      Path queriesFile = dir.resolve("src/main/java/app/database/queries/ReportQueries.java");
      assertThat(Files.exists(queriesFile)).isTrue();
      assertThat(Files.readString(queriesFile))
          .contains("@SqlQueries")
          .contains("public interface ReportQueries");

      int c2 = Console.of(app)
          .projectRoot(dir)
          .basePackage("app")
          .out(new PrintWriter(out, true))
          .run("make:provider", "BillingServiceProvider");
      assertThat(c2).isZero();
      Path providerFile = dir.resolve("src/main/java/app/providers/BillingServiceProvider.java");
      assertThat(Files.exists(providerFile)).isTrue();
      assertThat(Files.readString(providerFile))
          .contains("implements ServiceProvider")
          .contains("public void register(ApplicationBuilder app)");
    }
  }
}
