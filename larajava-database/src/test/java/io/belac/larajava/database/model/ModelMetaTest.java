package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ModelMetaTest {

  @Test
  void tableIsTheSnakePluralOfTheRecordNameUnlessGiven() {
    assertThat(Post_.META.table()).isEqualTo("posts");
    assertThat(User_.META.table()).isEqualTo("users");
    assertThat(Category_.META.table()).isEqualTo("categories");
    assertThat(Comment_.META.table()).isEqualTo("comments");
    assertThat(ApiToken_.META.table()).isEqualTo("personal_access_tokens");
  }

  @Test
  void columnsAreInComponentOrderWithoutRelationshipsOrCounts() {
    assertThat(Post_.META.columns()).containsExactly(
        "id", "user_id", "title", "body", "status", "votes", "rating", "published_at",
        "created_at", "updated_at");
    assertThat(Comment_.META.columns())
        .containsExactly("id", "post_id", "author_id", "content", "created_at");
  }

  @Test
  void constantsHoldTheColumnNames() {
    assertThat(Post_.ID).isEqualTo("id");
    assertThat(Post_.USER_ID).isEqualTo("user_id");
    assertThat(Post_.PUBLISHED_AT).isEqualTo("published_at");
    assertThat(Comment_.CONTENT).isEqualTo("content");
    assertThat(ApiToken_.RATE_LIMIT).isEqualTo("rate_limit");
  }

  @Test
  void hasColumnKnowsColumnsOnly() {
    assertThat(Post_.META.hasColumn("title")).isTrue();
    assertThat(Post_.META.hasColumn("user")).isFalse();
    assertThat(Post_.META.hasColumn("commentsCount")).isFalse();
    assertThat(Comment_.META.hasColumn("body")).isFalse();
  }

  @Test
  void keyIsTheIdComponentAsLongOrUuid() {
    assertThat(Post_.META.keyColumn()).isEqualTo("id");
    assertThat(Post_.META.keyType()).isEqualTo(KeyType.LONG);
    assertThat(ApiToken_.META.keyType()).isEqualTo(KeyType.UUID);
  }

  @Test
  void dbDefaultsAndTimestampsAreListed() {
    assertThat(User_.META.dbDefaultColumns()).containsExactly("admin", "credit");
    assertThat(Post_.META.dbDefaultColumns()).containsExactly("votes");
    assertThat(Tag_.META.dbDefaultColumns()).isEmpty();
    assertThat(Post_.META.createdAtColumn()).isEqualTo("created_at");
    assertThat(Post_.META.updatedAtColumn()).isEqualTo("updated_at");
    assertThat(Comment_.META.createdAtColumn()).isEqualTo("created_at");
    assertThat(Comment_.META.updatedAtColumn()).isNull();
    assertThat(Tag_.META.createdAtColumn()).isNull();
  }

  @Test
  void nullableAndRequiredColumnsAreKnown() {
    assertThat(Post_.META.isNullable(Post_.BODY)).isTrue();
    assertThat(Post_.META.isNullable(Post_.TITLE)).isFalse();
    assertThat(Post_.META.isNullable(Post_.ID)).isFalse();
    assertThatThrownBy(() -> Post_.META.isNullable("user"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Post has no column 'user'");
    assertThat(Post_.META.requiredColumns()).containsExactly("user_id", "title", "status");
    assertThat(User_.META.requiredColumns()).containsExactly("name", "email");
    assertThat(Comment_.META.requiredColumns()).containsExactly("post_id", "author_id", "content");
    assertThat(Category_.META.requiredColumns()).containsExactly("name");
    assertThat(ApiToken_.META.requiredColumns())
        .containsExactly("user_id", "name", "secret", "uses", "weight");
  }

  @Test
  void relationshipsResolveDefaultKeys() {
    assertThat(Post_.META.relations()).containsExactly(
        Relation.belongsTo("user", User.class, "user_id", "id"),
        Relation.hasMany("comments", Comment.class, "post_id", "id"),
        Relation.belongsToMany("tags", Tag.class, "post_tag", "post_id", "tag_id", "id", "id"));
    assertThat(Tag_.META.relations()).containsExactly(
        Relation.belongsToMany("posts", Post.class, "post_tag", "tag_id", "post_id", "id", "id"));
    assertThat(User_.META.relation("profile"))
        .isEqualTo(Relation.hasOne("profile", Profile.class, "user_id", "id"));
    assertThat(Profile_.META.relation("user"))
        .isEqualTo(Relation.belongsTo("user", User.class, "user_id", "id"));
  }

  @Test
  void relationshipsKeepGivenKeys() {
    assertThat(Comment_.META.relation("writer"))
        .isEqualTo(Relation.belongsTo("writer", User.class, "author_id", "id"));
    assertThat(User_.META.relation("roles")).isEqualTo(Relation.belongsToMany(
        "roles", Role.class, "role_members", "member_id", "role_id", "id", "id"));
    assertThat(Role_.META.relation("members")).isEqualTo(Relation.belongsToMany(
        "members", User.class, "role_members", "role_id", "member_id", "id", "id"));
    assertThat(Category_.META.relations()).containsExactly(
        Relation.belongsTo("parent", Category.class, "parent_id", "id"),
        Relation.hasMany("children", Category.class, "parent_id", "id"));
  }

  @Test
  void relationFieldsSayWhichSideHoldsEachKey() {
    Relation user = Post_.META.relation("user");
    assertThat(user).isNotNull();
    assertThat(user.kind()).isEqualTo(RelationKind.BELONGS_TO);
    assertThat(user.localKey()).isEqualTo("user_id");
    assertThat(user.relatedKey()).isEqualTo("id");
    assertThat(user.foreignKey()).isEqualTo("user_id");
    assertThat(user.table()).isNull();

    Relation comments = Post_.META.relation("comments");
    assertThat(comments).isNotNull();
    assertThat(comments.kind().isMany()).isTrue();
    assertThat(comments.localKey()).isEqualTo("id");
    assertThat(comments.foreignKey()).isEqualTo("post_id");

    Relation tags = Post_.META.relation("tags");
    assertThat(tags).isNotNull();
    assertThat(tags.table()).isEqualTo("post_tag");
    assertThatThrownBy(tags::foreignKey).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void relationIsNullForAnUnknownName() {
    assertThat(Post_.META.relation("title")).isNull();
    assertThat(Post_.META.relation("nope")).isNull();
    assertThat(ApiToken_.META.relation("user")).isNotNull();
  }

  @Test
  void aPivotIsGivenForBelongsToManyOnly() {
    assertThatThrownBy(() -> new Relation(
            "tags", RelationKind.BELONGS_TO_MANY, Tag.class, "id", "id", null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Relation(
            "user", RelationKind.BELONGS_TO, User.class, "user_id", "id", "x", "a", "b"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void countsNameTheirRelationship() {
    assertThat(Post_.META.counts()).containsExactly(new RelationCount("commentsCount", "comments"));
    assertThat(Post_.META.countComponent("comments")).isEqualTo("commentsCount");
    assertThat(Post_.META.countComponent("tags")).isNull();
    assertThat(Tag_.META.counts()).isEmpty();
  }

  @Test
  void ofFindsTheGeneratedClassOnce() {
    assertThat(ModelMeta.of(Post.class)).isSameAs(Post_.META);
    assertThat(ModelMeta.of(Post.class)).isSameAs(ModelMeta.of(Post.class));
    assertThat(ModelMeta.of(ApiToken.class).type()).isEqualTo(ApiToken.class);
  }

  @Test
  void ofSaysToAddTheProcessorWhenNothingWasGenerated() {
    assertThatThrownBy(() -> ModelMeta.of(NotAModel.class))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(NotAModel.class.getName() + "_ was not generated")
        .hasMessageContaining("@Model")
        .hasMessageContaining("larajava-processor");
  }
}
