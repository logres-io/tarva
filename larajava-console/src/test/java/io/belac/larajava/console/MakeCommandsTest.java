package io.belac.larajava.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class MakeCommandsTest {

  private static final Instant FIXED_TIME = Instant.parse("2026-12-12T10:15:30Z");

  @TempDir
  Path tempDir;

  @Test
  void namingHelpersConvertAndPluralize() {
    assertThat(Naming.studly("create_blog_posts_table")).isEqualTo("CreateBlogPostsTable");
    assertThat(Naming.studly("send-invoice")).isEqualTo("SendInvoice");
    assertThat(Naming.snake("BlogPost")).isEqualTo("blog_post");
    assertThat(Naming.snake("HTTPClient")).isEqualTo("http_client");
    assertThat(Naming.camel("BlogPost")).isEqualTo("blogPost");
    assertThat(Naming.kebab("SendDigest")).isEqualTo("send-digest");
    assertThat(Naming.plural("post")).isEqualTo("posts");
    assertThat(Naming.plural("category")).isEqualTo("categories");
    assertThat(Naming.plural("status")).isEqualTo("statuses");
    assertThat(Naming.plural("person")).isEqualTo("people");
    assertThat(Naming.plural("blog_post")).isEqualTo("blog_posts");
    assertThat(Naming.tableName("BlogPost")).isEqualTo("blog_posts");
    assertThat(Naming.migrationTimestamp(InstantSource.fixed(FIXED_TIME)))
        .isEqualTo("2026_12_12_101530");

    TargetName nested = Naming.parseTarget("Admin/BlogPost");
    assertThat(nested.subpackages()).containsExactly("admin");
    assertThat(nested.className()).isEqualTo("BlogPost");
    assertThat(nested.packageName("com.acme", "models")).isEqualTo("com.acme.models.admin");

    assertThatThrownBy(() -> Naming.parseTarget("../Escape"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Naming.parseTarget("class"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Naming.parseTarget("class/Post"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Naming.parseTarget("123Invalid"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void makeModelAllGeneratesModelMigrationInputPolicyAndRegistersMigration() throws IOException {
    Path migrationsDir = tempDir.resolve("src/main/java/app/database/migrations");
    Files.createDirectories(migrationsDir);
    Path migrationsRegistry = migrationsDir.resolve("Migrations.java");
    Files.writeString(
        migrationsRegistry,
        "package app.database.migrations;\n\n"
            + "import io.belac.larajava.database.migrations.Migration;\n"
            + "import java.util.List;\n\n"
            + "public final class Migrations {\n"
            + "  public static final List<Migration> ALL = List.of(\n"
            + "      Migration.of(\"2026_12_01_000000_create_users_table\", CreateUsersTable::run));\n"
            + "  private Migrations() {}\n"
            + "}\n",
        StandardCharsets.UTF_8);

    try (Application app = app()) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      int code = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(out, true))
          .err(new PrintWriter(err, true))
          .run("make:model", "Invoice", "--all");

      assertThat(code).isZero();
      assertThat(err.toString()).isEmpty();
      assertThat(out.toString())
          .contains("Created model: src/main/java/app/models/Invoice.java")
          .contains("Created migration: src/main/java/app/database/migrations/CreateInvoicesTable.java")
          .contains("Registered migration in Migrations.java: 2026_12_12_101530_create_invoices_table")
          .contains("Created input: src/main/java/app/http/requests/StoreInvoice.java")
          .contains("Created policy: src/main/java/app/policies/InvoicePolicy.java");

      assertThat(tempDir.resolve("src/main/java/app/models/package-info.java"))
          .content()
          .contains("@NullMarked")
          .contains("package app.models;");
      assertThat(tempDir.resolve("src/main/java/app/models/Invoice.java"))
          .content()
          .contains("@Model")
          .contains("public record Invoice(");
      assertThat(tempDir.resolve("src/main/java/app/database/migrations/CreateInvoicesTable.java"))
          .content()
          .contains("Schema.create(\"invoices\"");
      assertThat(migrationsRegistry)
          .content()
          .contains("Migration.of(\"2026_12_12_101530_create_invoices_table\", CreateInvoicesTable::run)");
      assertThat(tempDir.resolve("src/main/java/app/policies/InvoicePolicy.java"))
          .content()
          .contains("import app.models.Invoice;")
          .contains("Ability<U> update(Invoice invoice)");
    }
  }

  @Test
  void makeMigrationInfersCreateAndAlterTablesAndRegistersInEmptyList() throws IOException {
    Path migrationsDir = tempDir.resolve("src/main/java/app/database/migrations");
    Files.createDirectories(migrationsDir);
    Path migrationsRegistry = migrationsDir.resolve("Migrations.java");
    Files.writeString(
        migrationsRegistry,
        "package app.database.migrations;\n\n"
            + "import io.belac.larajava.database.migrations.Migration;\n"
            + "import java.util.List;\n\n"
            + "public final class Migrations {\n"
            + "  public static final List<Migration> ALL = List.of();\n"
            + "}\n",
        StandardCharsets.UTF_8);

    try (Application app = app()) {
      int createCode = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(new StringWriter(), true))
          .run("make:migration", "create_orders_table");
      assertThat(createCode).isZero();
      assertThat(tempDir.resolve("src/main/java/app/database/migrations/CreateOrdersTable.java"))
          .content()
          .contains("Schema.create(\"orders\"");

      int alterCode = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(new StringWriter(), true))
          .run("make:migration", "add_total_to_orders_table");
      assertThat(alterCode).isZero();
      assertThat(tempDir.resolve("src/main/java/app/database/migrations/AddTotalToOrdersTable.java"))
          .content()
          .contains("Schema.alter(\"orders\"");

      assertThat(migrationsRegistry)
          .content()
          .contains("Migration.of(\"2026_12_12_101530_create_orders_table\", CreateOrdersTable::run)")
          .contains("Migration.of(\"2026_12_12_101530_add_total_to_orders_table\", AddTotalToOrdersTable::run)");
    }
  }

  @Test
  void detectsBasePackageFromMainJavaAndRespectsForceFlag() throws IOException {
    Path mainFile = tempDir.resolve("src/main/java/com/acme/shop/Main.java");
    Files.createDirectories(mainFile.getParent());
    Files.writeString(mainFile, "package com.acme.shop;\npublic final class Main {}\n", StandardCharsets.UTF_8);

    try (Application app = app()) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      int first = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(out, true))
          .err(new PrintWriter(err, true))
          .run("make:event", "OrderPlaced");
      assertThat(first).isZero();
      Path eventFile = tempDir.resolve("src/main/java/com/acme/shop/events/OrderPlaced.java");
      assertThat(eventFile).exists().content().contains("package com.acme.shop.events;");

      StringWriter errSecond = new StringWriter();
      int second = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(new StringWriter(), true))
          .err(new PrintWriter(errSecond, true))
          .run("make:event", "OrderPlaced");
      assertThat(second).isEqualTo(1);
      assertThat(errSecond.toString()).contains("File already exists");

      int forced = Console.of(app)
          .projectRoot(tempDir)
          .out(new PrintWriter(new StringWriter(), true))
          .run("make:event", "OrderPlaced", "--force");
      assertThat(forced).isZero();
    }
  }

  @Test
  void allCoreGeneratorsProduceValidCompilableJava27Source() throws IOException {
    try (Application app = app()) {
      assertRunOk(app, "make:input", "StoreArticle");
      assertRunOk(app, "make:input", "ArticleFilter", "--query");
      assertRunOk(app, "make:handler", "Articles", "--resource");
      assertRunOk(app, "make:handler", "HealthCheck");
      assertRunOk(app, "make:middleware", "EnsureSubscribed");
      assertRunOk(app, "make:job", "SendInvoice");
      assertRunOk(app, "make:mail", "WelcomeMail");
      assertRunOk(app, "make:mailable", "ReceiptMail");
      assertRunOk(app, "make:notification", "InvoicePaid", "--mail", "--database", "--slack");
      assertRunOk(app, "make:event", "InvoiceCreated");
      assertRunOk(app, "make:policy", "BillingPolicy");
      assertRunOk(app, "make:command", "SendDigestCommand");
      assertRunOk(app, "make:test", "Billing", "--unit");
    }

    assertThat(tempDir.resolve("src/main/java/app/console/SendDigestCommand.java"))
        .content()
        .contains("name = \"app:send-digest\"");
    assertThat(tempDir.resolve("src/main/java/app/mail/ReceiptMail.java")).exists();
    assertThat(tempDir.resolve("src/test/java/app/BillingTest.java")).exists();

    List<Path> javaFiles = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(tempDir.resolve("src"))) {
      walk.filter(p -> p.toString().endsWith(".java")).forEach(javaFiles::add);
    }
    assertThat(javaFiles).isNotEmpty();

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertThat(compiler).isNotNull();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    Path outClasses = tempDir.resolve("compiled-classes");
    Files.createDirectories(outClasses);
    try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(javaFiles);
      List<String> options = List.of(
          "--release", "27",
          "-Xlint:all,-serial,-processing,-try,-classfile",
          "-Werror",
          "-classpath", System.getProperty("java.class.path"),
          "-d", outClasses.toString());
      Boolean ok = compiler.getTask(null, fm, diagnostics, options, null, units).call();
      List<String> errors = diagnostics.getDiagnostics().stream()
          .map(d -> d.getKind() + ": " + d.getSource() + ":" + d.getLineNumber() + " " + d.getMessage(null))
          .toList();
      assertThat(ok).withFailMessage("Compilation failed:\n" + String.join("\n", errors)).isTrue();
      assertThat(diagnostics.getDiagnostics().stream()
          .filter(d -> d.getKind() == Diagnostic.Kind.ERROR || d.getKind() == Diagnostic.Kind.WARNING)
          .toList()).isEmpty();
    }
  }

  private void assertRunOk(Application app, String... args) {
    StringWriter out = new StringWriter();
    StringWriter err = new StringWriter();
    int code = Console.of(app)
        .projectRoot(tempDir)
        .out(new PrintWriter(out, true))
        .err(new PrintWriter(err, true))
        .run(args);
    assertThat(code)
        .withFailMessage("Command %s failed (code %d): %s", List.of(args), code, err)
        .isZero();
  }

  private static Application app() {
    return Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withClock(InstantSource.fixed(FIXED_TIME))
        .build();
  }
}
