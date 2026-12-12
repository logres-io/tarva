package io.belac.larajava.processor;

import static io.belac.larajava.processor.Sources.USER;
import static io.belac.larajava.processor.Sources.model;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Each mistake is a compile error with a short message, on the line of the component (or of
/// the record) at fault. Model bodies start on line 9.
class ModelProcessorErrorsTest {

  @TempDir
  Path dir;

  private List<String> errors(SourceFile... sources) {
    return TestCompiler.process(dir, sources).errors();
  }

  private List<String> post(String body) {
    return errors(USER, model("Post", body));
  }

  @Test
  void modelMustBeARecord() {
    assertThat(errors(model("Post", """
        @Model
        public final class Post {}
        """)))
        .containsExactly("10: @Model goes on a record: declare Post as a record");
  }

  @Test
  void modelMustBeTopLevel() {
    assertThat(errors(model("Outer", """
        public final class Outer {
          @Model
          public record Post(long id) {}
        }
        """)))
        .containsExactly("11: @Model record Post must be top-level: move it to its own file");
  }

  @Test
  void modelNeedsAnId() {
    assertThat(post("""
        @Model
        public record Post(String title) {}
        """))
        .containsExactly(
            "10: @Model record Post needs an 'id' component: add `long id` or `UUID id`");
  }

  @Test
  void idMustBeLongOrUuid() {
    assertThat(post("""
        @Model
        public record Post(
            Long id,
            String title) {}
        """))
        .containsExactly("11: 'id' must be long or UUID, not Long");
  }

  @Test
  void columnTypeMustBeSupported() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            Object payload) {}
        """))
        .containsExactly("12: unsupported column type Object for 'payload': use long, "
            + "int, boolean, double, their boxes, String, BigDecimal, Instant, LocalDate, "
            + "LocalDateTime, UUID, byte[], Encrypted<T>, PasswordHash or an enum, or mark it as "
            + "a relationship");
  }

  @Test
  void primitiveCannotBeNullable() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @Nullable int votes) {}
        """))
        .containsExactly("12: 'votes' cannot be @Nullable because int is primitive: use Integer");
  }

  @Test
  void relationshipMustBeNullable() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @BelongsTo User user) {}
        """))
        .containsExactly("13: relationship 'user' must be @Nullable: it is null until loaded");
  }

  @Test
  void hasManyAndBelongsToManyNeedAList() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @HasMany @Nullable User users,
            @BelongsToMany @Nullable List<String> tags) {}
        """))
        .containsExactly(
            "12: @HasMany needs a List of a @Model record: declare 'users' as "
                + "@Nullable List<Model>",
            "13: String is not a @Model record: annotate it with @Model");
  }

  @Test
  void belongsToManyOnAPlainTypeIsRefused() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @BelongsToMany @Nullable User tags) {}
        """))
        .containsExactly("12: @BelongsToMany needs a List of a @Model record: declare 'tags' as "
            + "@Nullable List<Model>");
  }

  @Test
  void belongsToAndHasOneHoldOneModel() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @BelongsTo @Nullable List<User> user,
            @HasOne @Nullable List<User> owner) {}
        """))
        .containsExactly(
            "13: @BelongsTo holds one model, not a List: use @HasMany or @BelongsToMany",
            "14: @HasOne holds one model, not a List: use @HasMany or @BelongsToMany");
  }

  @Test
  void relatedTypeMustBeAModel() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long instantId,
            @BelongsTo @Nullable Instant instant) {}
        """))
        .containsExactly("13: Instant is not a @Model record: annotate it with @Model");
  }

  @Test
  void oneRelationshipAnnotationPerComponent() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @BelongsTo @HasOne @Nullable User user) {}
        """))
        .containsExactly("13: 'user' has more than one relationship annotation: keep one");
  }

  @Test
  void countGoesOnANullableInteger() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @HasMany @Nullable List<User> users,
            @Count("users") Integer usersCount,
            @Count("users") @Nullable Long userTotal) {}
        """))
        .contains(
            "13: @Count goes on a @Nullable Integer: declare 'usersCount' as @Nullable Integer",
            "14: @Count goes on a @Nullable Integer: declare 'userTotal' as @Nullable Integer");
  }

  @Test
  void countMustNameARelationship() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @BelongsTo @Nullable User user,
            @Count("comments") @Nullable Integer commentsCount) {}
        """))
        .containsExactly("14: @Count names 'comments', which is not a relationship of Post: "
            + "use one of [user]");
  }

  @Test
  void belongsToForeignKeyMustBeAColumn() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @BelongsTo @Nullable User author) {}
        """))
        .containsExactly("12: @BelongsTo foreign key 'author_id' is not a column of Post: "
            + "add a component for it or set foreignKey");
  }

  @Test
  void hasManyForeignKeyMustBeAColumnOfTheRelatedModel() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @HasMany @Nullable List<User> readers) {}
        """))
        .containsExactly("12: @HasMany foreign key 'post_id' is not a column of User: "
            + "add it to User or set foreignKey");
  }

  @Test
  void ownerKeyMustBeAColumnOfTheRelatedModel() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @BelongsTo(ownerKey = "uuid") @Nullable User user) {}
        """))
        .containsExactly("13: owner key 'uuid' is not a column of User: set ownerKey");
  }

  @Test
  void selfReferencingPivotNeedsItsColumns() {
    assertThat(errors(model("Person", """
        @Model
        public record Person(
            long id,
            @BelongsToMany @Nullable List<Person> friends) {}
        """)))
        .containsExactly("12: @BelongsToMany pivot columns are both 'person_id': "
            + "set parentColumn and relatedColumn");
  }

  @Test
  void timestampsMustBeInstants() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            java.time.LocalDateTime createdAt,
            String updatedAt) {}
        """))
        .containsExactly(
            "12: 'createdAt' must be an Instant: the framework sets it on create",
            "13: 'updatedAt' must be an Instant: the framework sets it on create and update");
  }

  @Test
  void twoComponentsCannotShareAColumn() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            String title,
            @Column("title") String heading) {}
        """))
        .containsExactly("13: column 'title' is already mapped by 'title': "
            + "give one of them another @Column");
  }

  @Test
  void aColumnCannotShareARelationshipName() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @Column("user") long userId,
            @BelongsTo(foreignKey = "user") @Nullable User user) {}
        """))
        .containsExactly("13: 'user' is also the column of 'userId': rename one of them");
  }

  @Test
  void aColumnCannotBeNamedMeta() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            String meta) {}
        """))
        .containsExactly("12: column 'meta' would be the constant META, which the generated "
            + "class cannot have: map it with @Column");
  }

  @Test
  void columnNamesMustBeIdentifiers() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            @Column("first name") String firstName) {}
        """))
        .containsExactly(
            "12: 'first name' is not a valid column name: use letters, digits and _");
  }

  @Test
  void relationshipsTakeNoColumnOptions() {
    assertThat(post("""
        @Model
        public record Post(
            long id,
            long userId,
            @DbDefault @BelongsTo @Nullable User user) {}
        """))
        .containsExactly(
            "13: @Column and @DbDefault apply to columns, not to relationship 'user'");
  }

  @Test
  void aValidModelHasNoErrors() {
    assertThat(post("""
        @Model
        public record Post(long id, long userId, @BelongsTo @Nullable User user) {}
        """))
        .isEmpty();
  }
}
