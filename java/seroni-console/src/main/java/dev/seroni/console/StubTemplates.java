package dev.seroni.console;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Source templates for `make:*` Artisan generators. Every template emits Java 27 code following
/// Seroni conventions (no nested classes, `///` Markdown Javadoc, `@NullMarked` packages,
/// `@ValueBased` value records).
final class StubTemplates {

  private StubTemplates() {}

  static String model(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.database.model.Model;\n"
        + "import java.time.Instant;\n\n"
        + "/// " + className + " model.\n"
        + "@Model\n"
        + "public record " + className + "(\n"
        + "    long id,\n"
        + "    Instant createdAt,\n"
        + "    Instant updatedAt) {}\n";
  }

  static String migration(
      String packageName,
      String className,
      @Nullable String createTable,
      @Nullable String alterTable) {
    String body;
    String doc;
    if (createTable != null && !createTable.isBlank()) {
      doc = "Creates `" + createTable + "`.";
      body = "    Schema.create(\"" + createTable + "\", table -> {\n"
          + "      table.id();\n"
          + "      table.timestamps();\n"
          + "    });\n";
    } else if (alterTable != null && !alterTable.isBlank()) {
      doc = "Updates `" + alterTable + "`.";
      body = "    Schema.alter(\"" + alterTable + "\", table -> {\n"
          + "      // table.string(\"column_name\").nullable();\n"
          + "    });\n";
    } else {
      doc = className + " migration.";
      body = "    // Schema.create(\"items\", table -> {\n"
          + "    //   table.id();\n"
          + "    //   table.timestamps();\n"
          + "    // });\n";
    }
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.database.schema.Schema;\n\n"
        + "/// " + doc + "\n"
        + "public final class " + className + " {\n\n"
        + "  private " + className + "() {}\n\n"
        + "  public static void run() {\n"
        + body
        + "  }\n"
        + "}\n";
  }

  static String formInput(
      String packageName,
      String className,
      @Nullable String fillsModelFqn,
      @Nullable String fillsModelSimple) {
    StringBuilder out = new StringBuilder();
    out.append("package ").append(packageName).append(";\n\n");
    out.append("import static dev.seroni.validation.Rule.field;\n");
    out.append("import static dev.seroni.validation.Rule.required;\n\n");
    if (fillsModelFqn != null && !fillsModelFqn.isBlank()) {
      out.append("import ").append(fillsModelFqn).append(";\n");
    }
    out.append("import dev.seroni.validation.Authorization;\n");
    out.append("import dev.seroni.validation.FormRequest;\n");
    out.append("import dev.seroni.validation.Input;\n");
    out.append("import dev.seroni.validation.Rules;\n\n");
    out.append("/// Validated request input for ").append(className).append(".\n");
    if (fillsModelSimple != null && !fillsModelSimple.isBlank()) {
      out.append("@Input(fills = ").append(fillsModelSimple).append(".class)\n");
    } else {
      out.append("@Input\n");
    }
    out.append("public record ").append(className).append("(String name) implements FormRequest {\n\n");
    out.append("  @Override\n");
    out.append("  public Authorization authorize() {\n");
    out.append("    return Authorization.allow();\n");
    out.append("  }\n\n");
    out.append("  @Override\n");
    out.append("  public Rules rules() {\n");
    out.append("    return Rules.of(\n");
    out.append("        field(\"name\", required()));\n");
    out.append("  }\n");
    out.append("}\n");
    return out.toString();
  }

  static String queryInput(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.validation.Default;\n"
        + "import dev.seroni.validation.QueryInput;\n"
        + "import org.jspecify.annotations.Nullable;\n\n"
        + "/// Lenient query-string filter for " + className + ".\n"
        + "@QueryInput\n"
        + "public record " + className + "(\n"
        + "    @Nullable String search,\n"
        + "    @Default(\"1\") int page,\n"
        + "    @Default(\"15\") int perPage) {}\n";
  }

  static String handler(
      String packageName,
      String className,
      boolean resource,
      @Nullable String modelFqn,
      @Nullable String modelSimple) {
    StringBuilder out = new StringBuilder();
    out.append("package ").append(packageName).append(";\n\n");
    if (modelFqn != null && modelSimple != null) {
      out.append("import ").append(modelFqn).append(";\n");
      out.append("import dev.seroni.database.model.Models;\n");
      out.append("import dev.seroni.database.pagination.Page;\n");
    }
    out.append("import dev.seroni.http.Request;\n");
    out.append("import dev.seroni.http.Response;\n");
    out.append("import java.util.Map;\n");
    out.append("\n/// HTTP handlers for ").append(className).append(".\n");
    out.append("public final class ").append(className).append(" {\n\n");
    out.append("  private ").append(className).append("() {}\n\n");
    if (!resource) {
      out.append("  public static Response handle(Request request) {\n");
      out.append("    return Response.json(Map.of(\"ok\", true));\n");
      out.append("  }\n");
    } else if (modelSimple != null) {
      String param = Naming.camel(modelSimple);
      out.append("  public static Response index(Request request) {\n");
      out.append("    return Response.json(Models.query(")
          .append(modelSimple)
          .append(".class).paginate(Page.fromRequest(15)));\n");
      out.append("  }\n\n");
      out.append("  public static Response show(Request request) {\n");
      out.append("    ")
          .append(modelSimple)
          .append(" item = Models.fromRoute(")
          .append(modelSimple)
          .append(".class, \"")
          .append(param)
          .append("\");\n");
      out.append("    return Response.json(item);\n");
      out.append("  }\n\n");
      out.append("  public static Response store(Request request) {\n");
      out.append("    return Response.json(201, Map.of(\"created\", true));\n");
      out.append("  }\n\n");
      out.append("  public static Response update(Request request) {\n");
      out.append("    ")
          .append(modelSimple)
          .append(" item = Models.fromRoute(")
          .append(modelSimple)
          .append(".class, \"")
          .append(param)
          .append("\");\n");
      out.append("    return Response.json(item);\n");
      out.append("  }\n\n");
      out.append("  public static Response destroy(Request request) {\n");
      out.append("    Models.delete(Models.fromRoute(")
          .append(modelSimple)
          .append(".class, \"")
          .append(param)
          .append("\"));\n");
      out.append("    return Response.noContent();\n");
      out.append("  }\n");
    } else {
      out.append("  public static Response index(Request request) {\n");
      out.append("    return Response.json(Map.of(\"data\", java.util.List.of()));\n");
      out.append("  }\n\n");
      out.append("  public static Response show(Request request) {\n");
      out.append("    return Response.json(Map.of(\"id\", request.param(\"id\")));\n");
      out.append("  }\n\n");
      out.append("  public static Response store(Request request) {\n");
      out.append("    return Response.json(201, Map.of(\"created\", true));\n");
      out.append("  }\n\n");
      out.append("  public static Response update(Request request) {\n");
      out.append("    return Response.json(Map.of(\"updated\", true));\n");
      out.append("  }\n\n");
      out.append("  public static Response destroy(Request request) {\n");
      out.append("    return Response.noContent();\n");
      out.append("  }\n");
    }
    out.append("}\n");
    return out.toString();
  }

  static String middleware(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.http.Handler;\n"
        + "import dev.seroni.http.Middleware;\n"
        + "import dev.seroni.http.Request;\n"
        + "import dev.seroni.http.Response;\n\n"
        + "/// " + className + " middleware.\n"
        + "public final class " + className + " implements Middleware {\n\n"
        + "  @Override\n"
        + "  public Response handle(Request request, Handler next) throws Exception {\n"
        + "    return next.handle(request);\n"
        + "  }\n"
        + "}\n";
  }

  static String job(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.ValueBased;\n\n"
        + "/// Queued job payload and handler for " + className + ".\n"
        + "///\n"
        + "/// Register on `QueueManager.builder().handle("
        + className + ".class, " + className + "::handle)`.\n"
        + "@ValueBased\n"
        + "public record " + className + "(long subjectId) {\n\n"
        + "  public static void handle(" + className + " job) {\n"
        + "    // Process job.\n"
        + "  }\n"
        + "}\n";
  }

  static String mail(String packageName, String className) {
    String subject = Naming.snake(className).replace('_', ' ');
    if (!subject.isEmpty()) {
      subject = Character.toUpperCase(subject.charAt(0)) + subject.substring(1);
    }
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.ValueBased;\n"
        + "import dev.seroni.mail.MailMessage;\n"
        + "import dev.seroni.mail.Mailable;\n\n"
        + "/// " + className + " mailable.\n"
        + "@ValueBased\n"
        + "public record " + className + "(String recipientName) implements Mailable {\n\n"
        + "  @Override\n"
        + "  public MailMessage build() {\n"
        + "    return MailMessage.create()\n"
        + "        .subject(\"" + subject + "\")\n"
        + "        .text(\"Hello \" + recipientName + \",\");\n"
        + "  }\n"
        + "}\n";
  }

  static String notification(
      String packageName,
      String className,
      boolean mail,
      boolean database,
      boolean slack) {
    List<String> channels = new ArrayList<>();
    if (mail || (!database && !slack)) {
      channels.add("\"mail\"");
    }
    if (database) {
      channels.add("\"database\"");
    }
    if (slack) {
      channels.add("\"slack\"");
    }
    boolean includeMail = mail || (!database && !slack);
    StringBuilder out = new StringBuilder();
    out.append("package ").append(packageName).append(";\n\n");
    out.append("import dev.seroni.ValueBased;\n");
    if (includeMail) {
      out.append("import dev.seroni.mail.MailMessage;\n");
    }
    out.append("import dev.seroni.notification.Notifiable;\n");
    out.append("import dev.seroni.notification.Notification;\n");
    if (slack) {
      out.append("import dev.seroni.notification.SlackMessage;\n");
    }
    out.append("import java.util.List;\n");
    if (database) {
      out.append("import java.util.Map;\n");
    }
    out.append("\n/// ").append(className).append(" notification.\n");
    out.append("@ValueBased\n");
    out.append("public record ").append(className).append("(String summary) implements Notification {\n\n");
    out.append("  @Override\n");
    out.append("  public List<String> via(Notifiable recipient) {\n");
    out.append("    return List.of(").append(String.join(", ", channels)).append(");\n");
    out.append("  }\n");
    if (includeMail) {
      out.append("\n  @Override\n");
      out.append("  public MailMessage toMail(Notifiable recipient) {\n");
      out.append("    return MailMessage.create()\n");
      out.append("        .subject(\"").append(className).append("\")\n");
      out.append("        .text(summary);\n");
      out.append("  }\n");
    }
    if (database) {
      out.append("\n  @Override\n");
      out.append("  public Map<String, Object> toDatabase(Notifiable recipient) {\n");
      out.append("    return Map.of(\"summary\", summary);\n");
      out.append("  }\n");
    }
    if (slack) {
      out.append("\n  @Override\n");
      out.append("  public SlackMessage toSlack(Notifiable recipient) {\n");
      out.append("    return SlackMessage.of(summary);\n");
      out.append("  }\n");
    }
    out.append("}\n");
    return out.toString();
  }

  static String event(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.ValueBased;\n\n"
        + "/// Domain event: " + className + ".\n"
        + "@ValueBased\n"
        + "public record " + className + "(long subjectId) {}\n";
  }

  static String policy(
      String packageName,
      String className,
      @Nullable String modelFqn,
      @Nullable String modelSimple) {
    StringBuilder out = new StringBuilder();
    out.append("package ").append(packageName).append(";\n\n");
    if (modelFqn != null && !modelFqn.isBlank()) {
      out.append("import ").append(modelFqn).append(";\n");
    }
    out.append("import dev.seroni.auth.Ability;\n");
    out.append("import dev.seroni.auth.AuthResponse;\n");
    out.append("import dev.seroni.auth.Authenticatable;\n\n");
    out.append("/// Authorization abilities for ")
        .append(modelSimple != null ? modelSimple : className)
        .append(".\n");
    out.append("public final class ").append(className).append(" {\n\n");
    out.append("  private ").append(className).append("() {}\n\n");
    if (modelSimple != null && !modelSimple.isBlank()) {
      String varName = Naming.camel(modelSimple);
      out.append("  public static <U extends Authenticatable> Ability<U> view(")
          .append(modelSimple)
          .append(' ')
          .append(varName)
          .append(") {\n");
      out.append("    return user -> AuthResponse.allow();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> create() {\n");
      out.append("    return user -> AuthResponse.allow();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> update(")
          .append(modelSimple)
          .append(' ')
          .append(varName)
          .append(") {\n");
      out.append("    return user -> AuthResponse.deny();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> delete(")
          .append(modelSimple)
          .append(' ')
          .append(varName)
          .append(") {\n");
      out.append("    return user -> AuthResponse.deny();\n");
      out.append("  }\n");
    } else {
      out.append("  public static <U extends Authenticatable> Ability<U> view() {\n");
      out.append("    return user -> AuthResponse.allow();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> create() {\n");
      out.append("    return user -> AuthResponse.allow();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> update() {\n");
      out.append("    return user -> AuthResponse.deny();\n");
      out.append("  }\n\n");
      out.append("  public static <U extends Authenticatable> Ability<U> delete() {\n");
      out.append("    return user -> AuthResponse.deny();\n");
      out.append("  }\n");
    }
    out.append("}\n");
    return out.toString();
  }

  static String factory(
      String packageName, String className, String modelFqn, String modelSimple) {
    return "package " + packageName + ";\n\n"
        + "import " + modelFqn + ";\n"
        + "import dev.seroni.database.Values;\n"
        + "import dev.seroni.database.factory.Factory;\n"
        + "import dev.seroni.database.factory.FakeData;\n\n"
        + "/// Model factory for [" + modelSimple + "].\n"
        + "public final class " + className + " extends Factory<" + modelSimple + "> {\n\n"
        + "  public static " + className + " factory() {\n"
        + "    return new " + className + "();\n"
        + "  }\n\n"
        + "  @Override\n"
        + "  protected Class<" + modelSimple + "> modelType() {\n"
        + "    return " + modelSimple + ".class;\n"
        + "  }\n\n"
        + "  @Override\n"
        + "  protected Values definition(FakeData fake) {\n"
        + "    return Values.of();\n"
        + "  }\n"
        + "}\n";
  }

  static String seeder(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.database.seeding.Seeder;\n\n"
        + "/// Database seeder `" + className + "`.\n"
        + "public final class " + className + " implements Seeder {\n\n"
        + "  @Override\n"
        + "  public void run() throws Exception {\n"
        + "    // Seed records using Models, DB, or Factories.\n"
        + "  }\n"
        + "}\n";
  }

  static String command(String packageName, String className, String commandName) {
    return "package " + packageName + ";\n\n"
        + "import java.util.concurrent.Callable;\n"
        + "import picocli.CommandLine.Command;\n"
        + "import picocli.CommandLine.Model.CommandSpec;\n"
        + "import picocli.CommandLine.Spec;\n\n"
        + "/// Console command `" + commandName + "`.\n"
        + "@Command(name = \"" + commandName + "\", description = \"Run " + commandName + ".\")\n"
        + "public final class " + className + " implements Callable<Integer> {\n\n"
        + "  @Spec\n"
        + "  @SuppressWarnings(\"NullAway.Init\")\n"
        + "  CommandSpec spec;\n\n"
        + "  @Override\n"
        + "  public Integer call() {\n"
        + "    spec.commandLine().getOut().println(\"" + commandName + " completed.\");\n"
        + "    return 0;\n"
        + "  }\n"
        + "}\n";
  }

  static String test(String packageName, String className, boolean unit) {
    if (unit) {
      return "package " + packageName + ";\n\n"
          + "import static org.assertj.core.api.Assertions.assertThat;\n\n"
          + "import org.junit.jupiter.api.Test;\n\n"
          + "/// Unit tests for " + className + ".\n"
          + "final class " + className + " {\n\n"
          + "  @Test\n"
          + "  void example() {\n"
          + "    assertThat(true).isTrue();\n"
          + "  }\n"
          + "}\n";
    }
    return "package " + packageName + ";\n\n"
        + "import static org.assertj.core.api.Assertions.assertThat;\n\n"
        + "import dev.seroni.config.Env;\n"
        + "import dev.seroni.foundation.Application;\n"
        + "import dev.seroni.http.Response;\n"
        + "import dev.seroni.testing.TestClient;\n"
        + "import java.util.Map;\n"
        + "import org.junit.jupiter.api.Test;\n\n"
        + "/// Feature tests for " + className + ".\n"
        + "final class " + className + " {\n\n"
        + "  @Test\n"
        + "  void returnsSuccessfulResponse() {\n"
        + "    try (Application app = Application.configure(Env.of(Map.of(\"APP_ENV\", \"testing\")))\n"
        + "        .withRouting(router -> router.get(\"/health\", req -> Response.text(\"ok\")))\n"
        + "        .build()) {\n"
        + "      String body = TestClient.of(app).get(\"/health\").assertOk().text();\n"
        + "      assertThat(body).isEqualTo(\"ok\");\n"
        + "    }\n"
        + "  }\n"
        + "}\n";
  }

  static String queries(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.database.sql.Sql;\n"
        + "import dev.seroni.database.sql.SqlQueries;\n"
        + "import java.util.List;\n\n"
        + "/// Compile-time verified SQL queries: " + className + ".\n"
        + "@SqlQueries\n"
        + "public interface " + className + " {\n\n"
        + "  @Sql(\"select count(*) from users\")\n"
        + "  long countUsers();\n\n"
        + "  @Sql(\"select id from users where id in (:ids)\")\n"
        + "  List<Long> findExistingIds(List<Long> ids);\n"
        + "}\n";
  }

  static String provider(String packageName, String className) {
    return "package " + packageName + ";\n\n"
        + "import dev.seroni.foundation.Application;\n"
        + "import dev.seroni.foundation.ApplicationBuilder;\n"
        + "import dev.seroni.provider.ServiceProvider;\n\n"
        + "/// Service provider: " + className + ".\n"
        + "public final class " + className + " implements ServiceProvider {\n\n"
        + "  @Override\n"
        + "  public void register(ApplicationBuilder app) {\n"
        + "    // Register services, middleware aliases, and routes.\n"
        + "  }\n\n"
        + "  @Override\n"
        + "  public void boot(Application app) {\n"
        + "    // Run post-boot initialization.\n"
        + "  }\n"
        + "}\n";
  }
}
