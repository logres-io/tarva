package dev.seroni.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class VersionAndSqlQueriesProcessorTest {

  @Test
  void generatesVersionColumnAndExcludesVersionFromRequiredColumns(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(SourceFile.of("app.Account", """
            package app;
            import dev.seroni.database.model.Model;
            import dev.seroni.database.model.Version;

            @Model
            public record Account(long id, String owner, long balance, @Version long version) {}
            """)));
    assertThat(result.success()).as("errors: " + result.errors()).isTrue();
    String src = result.source("app/Account_.java");
    assertThat(src)
        .contains("versionColumn()")
        .contains("return VERSION;")
        .contains("requiredColumns = List.of(OWNER, BALANCE);");
  }

  @Test
  void rejectsInvalidVersionColumnTypesAndDuplicates(@TempDir Path dir) {
    Compilation wrongType = TestCompiler.compile(
        dir.resolve("t1"), true, List.of(), List.of(),
        List.of(SourceFile.of("app.Bad1", """
            package app;
            import dev.seroni.database.model.Model;
            import dev.seroni.database.model.Version;

            @Model
            public record Bad1(long id, @Version String version) {}
            """)));
    assertThat(wrongType.success()).isFalse();
    assertThat(wrongType.errors()).anyMatch(e -> e.contains("@Version") && e.contains("long or int"));

    Compilation duplicate = TestCompiler.compile(
        dir.resolve("t2"), true, List.of(), List.of(),
        List.of(SourceFile.of("app.Bad2", """
            package app;
            import dev.seroni.database.model.Model;
            import dev.seroni.database.model.Version;

            @Model
            public record Bad2(long id, @Version long v1, @Version int v2) {}
            """)));
    assertThat(duplicate.success()).isFalse();
    assertThat(duplicate.errors()).anyMatch(e -> e.contains("at most one @Version"));
  }

  @Test
  void generatesTypedSqlImplementationAndDtoRowMapper(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(
            SourceFile.of("app.PostRow", """
                package app;
                public record PostRow(long id, String title, String authorName) {}
                """),
            SourceFile.of("app.PostQueries", """
                package app;
                import dev.seroni.database.sql.Sql;
                import dev.seroni.database.sql.SqlQueries;
                import java.util.List;
                import java.util.Optional;

                @SqlQueries
                public interface PostQueries {
                  @Sql("SELECT p.id, p.title, u.name AS author_name FROM posts p JOIN users u ON u.id = p.user_id WHERE p.id IN (:ids) AND p.title != 'a:b' AND p.id = :ids::bigint")
                  List<PostRow> findMany(List<Long> ids);

                  @Sql("SELECT p.id, p.title, u.name AS author_name FROM posts p JOIN users u ON u.id = p.user_id WHERE p.id = :id")
                  Optional<PostRow> findOne(long id);

                  @Sql("UPDATE posts SET title = :title WHERE id = :id")
                  int rename(long id, String title);
                }
                """)));
    assertThat(result.success()).as("errors: " + result.errors()).isTrue();
    String impl = result.source("app/PostQueries_.java");
    assertThat(impl)
        .contains("public final class PostQueries_ implements PostQueries")
        .contains("SqlSupport.bind(ids)")
        .contains("PostQueries_PostRow_RowMapper.INSTANCE")
        .contains("SqlSupport.executeInt(");
    assertThat(result.source("app/PostQueries_PostRow_RowMapper_Rows.java"))
        .contains("requireIndex(first, \"author_name\", \"PostRow\")");
  }

  @Test
  void rejectsMissingOrUnusedSqlParametersAndUnknownSchemaTables(@TempDir Path dir) throws Exception {
    Compilation missingParam = TestCompiler.compile(
        dir.resolve("m1"), true, List.of(), List.of(),
        List.of(SourceFile.of("app.BadQueries", """
            package app;
            import dev.seroni.database.sql.Sql;
            import dev.seroni.database.sql.SqlQueries;

            @SqlQueries
            public interface BadQueries {
              @Sql("SELECT count(*) FROM posts WHERE user_id = :authorId")
              long countByAuthor(long userId);
            }
            """)));
    assertThat(missingParam.success()).isFalse();
    assertThat(missingParam.errors()).anyMatch(e -> e.contains(":authorId"));
    assertThat(missingParam.errors()).anyMatch(e -> e.contains("userId"));

    Path classes = dir.resolve("m2").resolve("classes");
    Files.createDirectories(classes.resolve("sql"));
    Files.writeString(
        classes.resolve("sql/schema.sql"),
        "CREATE TABLE posts (id BIGINT PRIMARY KEY, title TEXT NOT NULL);\n",
        StandardCharsets.UTF_8);

    Compilation badTable = TestCompiler.compile(
        dir.resolve("m2"), true, List.of(), List.of(classes),
        List.of(SourceFile.of("app.SchemaCheckedQueries", """
            package app;
            import dev.seroni.database.sql.Sql;
            import dev.seroni.database.sql.SqlQueries;

            @SqlQueries(schema = "sql/schema.sql")
            public interface SchemaCheckedQueries {
              @Sql("SELECT count(*) FROM nonexistent_table")
              long countMissing();
            }
            """)));
    assertThat(badTable.success()).isFalse();
    assertThat(badTable.errors()).anyMatch(e -> e.contains("nonexistent_table"));
  }
}
