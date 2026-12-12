package io.belac.larajava.processor;

import static io.belac.larajava.processor.Sources.USER;
import static io.belac.larajava.processor.Sources.model;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RustErgonomicsProcessorTest {

  private static final SourceFile SECRET_USER = SourceFile.of("app.SecretUser", """
      package app;

      import io.belac.larajava.crypt.Encrypted;
      import io.belac.larajava.database.model.Model;
      import io.belac.larajava.hash.PasswordHash;
      import org.jspecify.annotations.Nullable;

      @Model
      public record SecretUser(
          long id,
          String email,
          Encrypted<String> githubToken,
          @Nullable Encrypted<String> backupToken,
          PasswordHash password) {}
      """);

  @TempDir
  Path dir;

  @Test
  void encryptedAndPasswordHashColumnsRejectEqAtCompileTime() {
    Compilation processed = TestCompiler.process(dir.resolve("proc"), SECRET_USER);
    assertThat(processed.errors()).isEmpty();
    assertThat(processed.source("app/SecretUser_.java"))
        .contains("public static final EncryptedColumn<SecretUser> githubToken =")
        .contains("public static final EncryptedColumn<SecretUser> password =")
        .contains("public static final StringColumn<SecretUser> email =")
        .contains("public boolean hasCustomWrite()")
        .contains("public @Nullable Object encodeColumn(String column, @Nullable Object value)")
        .contains("public boolean needsReencrypt(SecretUser model, String column)")
        .doesNotContain("out.column(GITHUB_TOKEN")
        .doesNotContain("out.column(PASSWORD");

    // Valid usage: isNull / isNotNull on encrypted columns, eq on email -> zero warnings.
    SourceFile okCaller = SourceFile.of("app.OkCaller", """
        package app;

        import io.belac.larajava.database.model.Predicate;

        public final class OkCaller {
          public static Predicate<SecretUser> filter() {
            return SecretUser_.email.eq("ada@example.com")
                .and(SecretUser_.githubToken.isNotNull())
                .and(SecretUser_.backupToken.isNull())
                .and(SecretUser_.password.isNotNull());
          }
        }
        """);
    Compilation ok = TestCompiler.compile(dir.resolve("ok"), false,
        List.of("-Xlint:all", "-Werror"), List.of(),
        withGenerated(processed, SECRET_USER, okCaller));
    assertThat(ok.diagnostics()).isEmpty();
    assertThat(ok.success()).isTrue();

    // Invalid usage: .eq(...) on an encrypted column must NOT compile!
    SourceFile badCaller = SourceFile.of("app.BadCaller", """
        package app;

        import io.belac.larajava.database.model.Predicate;

        public final class BadCaller {
          public static Predicate<SecretUser> filter() {
            return SecretUser_.githubToken.eq("secret");
          }
        }
        """);
    Compilation bad = TestCompiler.compile(dir.resolve("bad"), false, List.of(), List.of(),
        withGenerated(processed, SECRET_USER, badCaller));
    assertThat(bad.success()).isFalse();
    assertThat(bad.errors()).anyMatch(e -> e.contains("cannot find symbol") && e.contains("eq"));
  }

  @Test
  void typedColumnRejectsWrongValueTypeAtCompileTime() {
    SourceFile post = model("Post", """
        @Model
        public record Post(long id, long votes, String title) {}
        """);
    Compilation processed = TestCompiler.process(dir.resolve("proc"), post);
    assertThat(processed.errors()).isEmpty();

    SourceFile badCaller = SourceFile.of("app.BadType", """
        package app;

        import io.belac.larajava.database.model.Predicate;

        public final class BadType {
          public static Predicate<Post> filter() {
            return Post_.votes.eq("not-a-long");
          }
        }
        """);
    Compilation bad = TestCompiler.compile(dir.resolve("bad"), false, List.of(), List.of(),
        withGenerated(processed, post, badCaller));
    assertThat(bad.success()).isFalse();
  }

  @Test
  void fillInputRejectsUnknownModelColumnAtCompileTime() {
    SourceFile badForm = SourceFile.of("app.BadUserForm", """
        package app;

        import io.belac.larajava.validation.Input;

        @Input(fills = User.class)
        public record BadUserForm(String name, String bogusColumn) {}
        """);
    Compilation c = TestCompiler.process(dir, USER, badForm);
    assertThat(c.errors()).hasSize(1);
    assertThat(c.errors().getFirst())
        .contains("bogus_column")
        .contains("not a column of User");
  }

  @Test
  void fillInputTransformAndQueryInputCompileWithoutWarnings() {
    SourceFile status = SourceFile.of("app.Status", """
        package app;

        public enum Status { OPEN, CLOSED }
        """);
    SourceFile form = SourceFile.of("app.UpdateUserForm", """
        package app;

        import io.belac.larajava.validation.Authorization;
        import io.belac.larajava.validation.Fill;
        import io.belac.larajava.validation.FormRequest;
        import io.belac.larajava.validation.Input;
        import io.belac.larajava.validation.Rules;
        import io.belac.larajava.validation.Sometimes;
        import io.belac.larajava.validation.Transform;
        import io.belac.larajava.validation.TransformKind;
        import java.util.List;

        @Input(fills = User.class)
        public record UpdateUserForm(
            @Fill(column = "name")
            @Transform({TransformKind.SQUISH})
            Sometimes<String> fullName,
            @Fill(skip = true) List<Long> roleIds)
            implements FormRequest {
          @Override
          public Authorization authorize() {
            return Authorization.allow();
          }

          @Override
          public Rules rules() {
            return Rules.of();
          }
        }
        """);
    SourceFile query = SourceFile.of("app.IssueFilter", """
        package app;

        import io.belac.larajava.validation.Default;
        import io.belac.larajava.validation.QueryInput;
        import io.belac.larajava.validation.Transform;
        import io.belac.larajava.validation.TransformKind;
        import java.util.List;
        import org.jspecify.annotations.Nullable;

        @QueryInput
        public record IssueFilter(
            @Default("OPEN") Status status,
            @Nullable Long assigneeId,
            @Default("1") int page,
            @Transform(TransformKind.TRIM) @Nullable String q,
            List<Long> labels) {}
        """);

    Compilation processed = TestCompiler.process(dir.resolve("proc"), USER, status, form, query);
    assertThat(processed.errors()).isEmpty();
    assertThat(processed.source("app/UpdateUserForm_.java"))
        .contains("public boolean hasTransforms()")
        .contains("Transforms.transformData(out, FULL_NAME, TransformKind.SQUISH)")
        .contains("public Map<String, @Nullable Object> fillValues(UpdateUserForm input)")
        .contains("map.put(\"name\", input.fullName().value())")
        .doesNotContain("map.put(\"role_ids\"");
    assertThat(processed.source("app/IssueFilter_.java"))
        .contains("QueryBind.lenientDefault(data, STATUS, statusConverter, Status.OPEN)")
        .contains("QueryBind.lenientNullable(data, ASSIGNEE_ID, Convert.LONG)")
        .contains("QueryBind.lenientInt(data, PAGE, 1)")
        .contains("QueryBind.lenientList(data, LABELS, Convert.LONG)");

    Compilation compiled = TestCompiler.compile(dir.resolve("compiled"), false,
        List.of("-Xlint:all", "-Werror"), List.of(),
        withGenerated(processed, USER, status, form, query));
    assertThat(compiled.diagnostics()).isEmpty();
    assertThat(compiled.success()).isTrue();
  }

  @Test
  void queryInputRejectsInvalidDefaultAtCompileTime() {
    SourceFile bad = SourceFile.of("app.BadFilter", """
        package app;

        import io.belac.larajava.validation.Default;
        import io.belac.larajava.validation.QueryInput;

        @QueryInput
        public record BadFilter(@Default("nope") int page) {}
        """);
    Compilation c = TestCompiler.process(dir, bad);
    assertThat(c.errors()).hasSize(1);
    assertThat(c.errors().getFirst()).contains("@Default(\"nope\")");
  }

  private static List<SourceFile> withGenerated(Compilation processed, SourceFile... sources) {
    List<SourceFile> all = new ArrayList<>(List.of(sources));
    for (Map.Entry<String, String> e : processed.generated().entrySet()) {
      String name = e.getKey().substring(0, e.getKey().length() - ".java".length());
      all.add(SourceFile.of(name.replace('/', '.'), e.getValue()));
    }
    return all;
  }
}
