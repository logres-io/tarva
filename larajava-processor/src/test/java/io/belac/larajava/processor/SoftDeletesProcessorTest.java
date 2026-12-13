package io.belac.larajava.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SoftDeletesProcessorTest {

  @Test
  void generatesSoftDeleteColumnOverride(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(SourceFile.of("app.Note", """
            package app;
            import io.belac.larajava.database.model.Model;
            import io.belac.larajava.database.model.SoftDeletes;
            import java.time.Instant;
            import org.jspecify.annotations.Nullable;

            @Model
            @SoftDeletes
            public record Note(long id, String body, @Nullable Instant deletedAt) {}
            """)));
    assertThat(result.success()).as("errors: " + result.errors()).isTrue();
    assertThat(result.source("app/Note_.java"))
        .contains("softDeleteColumn()")
        .contains("return DELETED_AT;");
  }

  @Test
  void rejectsMissingDeletedAtColumn(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(SourceFile.of("app.Note", """
            package app;
            import io.belac.larajava.database.model.Model;
            import io.belac.larajava.database.model.SoftDeletes;

            @Model
            @SoftDeletes
            public record Note(long id, String body) {}
            """)));
    assertThat(result.success()).isFalse();
    assertThat(result.errors()).anyMatch(e -> e.contains("@SoftDeletes") && e.contains("deleted_at"));
  }

  @Test
  void rejectsNonNullableOrWrongTypeDeletedAtColumn(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(SourceFile.of("app.Note", """
            package app;
            import io.belac.larajava.database.model.Model;
            import io.belac.larajava.database.model.SoftDeletes;
            import java.time.Instant;

            @Model
            @SoftDeletes
            public record Note(long id, String body, Instant deletedAt) {}
            """)));
    assertThat(result.success()).isFalse();
    assertThat(result.errors()).anyMatch(e -> e.contains("must be a @Nullable Instant"));
  }
}
