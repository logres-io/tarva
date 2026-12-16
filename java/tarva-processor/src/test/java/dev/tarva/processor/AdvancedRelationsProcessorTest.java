package dev.tarva.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AdvancedRelationsProcessorTest {

  @Test
  void generatesMorphAndThroughRelationMetadata(@TempDir Path dir) {
    Compilation result = TestCompiler.compile(
        dir, true, List.of(), List.of(),
        List.of(
            SourceFile.of("app.Image", """
                package app;
                import dev.tarva.database.model.Model;

                @Model
                public record Image(long id, String imageableType, long imageableId, String url) {}
                """),
            SourceFile.of("app.Tag", """
                package app;
                import dev.tarva.database.model.Model;

                @Model
                public record Tag(long id, String name) {}
                """),
            SourceFile.of("app.Post", """
                package app;
                import dev.tarva.database.model.Model;
                import dev.tarva.database.model.MorphMany;
                import dev.tarva.database.model.MorphOne;
                import dev.tarva.database.model.MorphToMany;
                import java.util.List;
                import org.jspecify.annotations.Nullable;

                @Model
                public record Post(
                    long id,
                    long userId,
                    @MorphOne(name = "imageable") @Nullable Image cover,
                    @MorphMany(name = "imageable", type = "blog_post") @Nullable List<Image> gallery,
                    @MorphToMany(name = "taggable") @Nullable List<Tag> tags) {}
                """),
            SourceFile.of("app.Comment", """
                package app;
                import dev.tarva.database.model.Model;

                @Model
                public record Comment(long id, long postId, String body) {}
                """),
            SourceFile.of("app.User", """
                package app;
                import dev.tarva.database.model.HasManyThrough;
                import dev.tarva.database.model.HasOneThrough;
                import dev.tarva.database.model.Model;
                import java.util.List;
                import org.jspecify.annotations.Nullable;

                @Model
                public record User(
                    long id,
                    @HasManyThrough(through = Post.class) @Nullable List<Comment> comments,
                    @HasOneThrough(through = Post.class) @Nullable Comment featuredComment) {}
                """)));

    assertThat(result.success()).as("errors: " + result.errors()).isTrue();
    String postMeta = result.source("app/Post_.java").replaceAll("\\s+", " ");
    assertThat(postMeta)
        .contains("Relation.morphOne(\"cover\", Image.class, \"imageable_type\", \"post\", \"imageable_id\", \"id\")")
        .contains("Relation.morphMany(\"gallery\", Image.class, \"imageable_type\", \"blog_post\", \"imageable_id\", \"id\")")
        .contains("Relation.morphToMany(\"tags\", Tag.class, \"taggables\", \"taggable_type\", \"post\", \"taggable_id\", \"tag_id\", \"id\", \"id\")");
    String userMeta = result.source("app/User_.java").replaceAll("\\s+", " ");
    assertThat(userMeta)
        .contains("Relation.hasManyThrough(\"comments\", Comment.class, Post.class, \"posts\", \"user_id\", \"post_id\", \"id\", \"id\")")
        .contains("Relation.hasOneThrough(\"featuredComment\", Comment.class, Post.class, \"posts\", \"user_id\", \"post_id\", \"id\", \"id\")");
  }

  @Test
  void rejectsMissingMorphColumnsAndInvalidThroughModel(@TempDir Path dir) {
    Compilation badMorph = TestCompiler.compile(
        dir.resolve("bad-morph"), true, List.of(), List.of(),
        List.of(
            SourceFile.of("app.Image", """
                package app;
                import dev.tarva.database.model.Model;

                @Model
                public record Image(long id, String url) {}
                """),
            SourceFile.of("app.Post", """
                package app;
                import dev.tarva.database.model.Model;
                import dev.tarva.database.model.MorphOne;
                import org.jspecify.annotations.Nullable;

                @Model
                public record Post(long id, @MorphOne(name = "imageable") @Nullable Image cover) {}
                """)));
    assertThat(badMorph.success()).isFalse();
    assertThat(badMorph.errors()).anyMatch(e -> e.contains("imageable_type"));
    assertThat(badMorph.errors()).anyMatch(e -> e.contains("imageable_id"));

    Compilation badThrough = TestCompiler.compile(
        dir.resolve("bad-through"), true, List.of(), List.of(),
        List.of(
            SourceFile.of("app.Comment", """
                package app;
                import dev.tarva.database.model.Model;

                @Model
                public record Comment(long id, long postId, String body) {}
                """),
            SourceFile.of("app.User", """
                package app;
                import dev.tarva.database.model.HasManyThrough;
                import dev.tarva.database.model.Model;
                import java.util.List;
                import org.jspecify.annotations.Nullable;

                @Model
                public record User(
                    long id,
                    @HasManyThrough(through = String.class) @Nullable List<Comment> comments) {}
                """)));
    assertThat(badThrough.success()).isFalse();
    assertThat(badThrough.errors()).anyMatch(e -> e.contains("through must be a @Model record"));
  }
}
