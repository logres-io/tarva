package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.QueryException;
import io.belac.larajava.database.Values;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ModelWriteTest {

  private static final Instant NOW = ModelTestDb.START.truncatedTo(ChronoUnit.MICROS);

  private ModelTestDb t;

  @BeforeEach
  void open() {
    t = ModelTestDb.open();
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static User user(String name) {
    return Models.create(User.class, Values.of(User_.NAME, name, User_.EMAIL, name + "@x.test"));
  }

  private static Post post(long userId, String title) {
    return Models.create(Post.class, Values.of(
        Post_.USER_ID, userId, Post_.TITLE, title, Post_.STATUS, PostStatus.DRAFT));
  }

  // ---- create ----------------------------------------------------------------------------

  @Test
  void createSetsTimestampsLeavesDbDefaultsToTheDatabaseAndReadsTheRowBack() throws Exception {
    Captured<User> run = t.capture(() -> user("Ada"));
    User ada = run.result();

    assertThat(ada.id()).isPositive();
    assertThat(ada.name()).isEqualTo("Ada");
    assertThat(ada.admin()).isFalse();
    assertThat(ada.credit()).isEqualByComparingTo("5");
    assertThat(ada.createdAt()).isEqualTo(NOW);
    assertThat(ada.updatedAt()).isEqualTo(NOW);
    assertThat(ada.profile()).isNull();
    assertThat(run.statements()).hasSize(2);
    assertThat(run.statements().get(0)).isEqualTo(
        "insert into \"users\" (\"name\", \"email\", \"created_at\", \"updated_at\")"
            + " values (?, ?, ?, ?)");
    assertThat(run.statements().get(1)).startsWith("select ").endsWith(
        " from \"users\" where \"users\".\"id\" = ? limit ?");
  }

  @Test
  void createWithEveryDbDefaultGivenRunsOnlyTheInsertAndBuildsTheModelFromTheValues()
      throws Exception {
    Captured<User> run = t.capture(() -> Models.create(User.class, Values.of(
        User_.NAME, "Root", User_.EMAIL, "r@x.test", User_.ADMIN, true,
        User_.CREDIT, 12)));
    User root = run.result();

    assertThat(run.statements()).containsExactly(
        "insert into \"users\" (\"name\", \"email\", \"admin\", \"credit\", \"created_at\","
            + " \"updated_at\") values (?, ?, ?, ?, ?, ?)");
    assertThat(root).isEqualTo(new User(root.id(), "Root", "r@x.test", true,
        new java.math.BigDecimal(12), NOW, NOW, null, null, null, null));
    assertThat(root.id()).isPositive();
    User stored = t.call(() -> Models.find(User.class, root.id()));
    assertThat(stored.credit()).isEqualByComparingTo("12");
    assertThat(Models.is(stored, root)).isTrue();
  }

  @Test
  void createUsesGivenDbDefaultAndTimestampValues() throws Exception {
    Instant earlier = Instant.parse("2020-01-01T00:00:00Z");
    User root = t.call(() -> Models.create(User.class, Values.of(
        User_.NAME, "Root", User_.EMAIL, "r@x.test", User_.ADMIN, true,
        User_.CREDIT, new BigDecimal("12.50"), User_.CREATED_AT, earlier)));

    assertThat(root.admin()).isTrue();
    assertThat(root.credit()).isEqualByComparingTo("12.5");
    assertThat(root.createdAt()).isEqualTo(earlier);
    assertThat(root.updatedAt()).isEqualTo(NOW);
  }

  @Test
  void createOfAModelWithoutDbDefaultsRunsOnlyTheInsert() throws Exception {
    Captured<Tag> run = t.capture(() -> Models.create(Tag.class, Values.of(Tag_.NAME, "java")));
    assertThat(run.result()).isEqualTo(new Tag(run.result().id(), "java", null));
    assertThat(run.result().id()).isPositive();
    assertThat(run.statements()).containsExactly("insert into \"tags\" (\"name\") values (?)");
    assertThat(t.call(() -> Models.find(Tag.class, run.result().id()))).isEqualTo(run.result());
  }

  @Test
  void createWithARawValueReadsTheRowBack() throws Exception {
    Captured<Tag> run = t.capture(
        () -> Models.create(Tag.class, Values.of(Tag_.NAME, DB.raw("upper(?)", "java"))));
    assertThat(run.result().name()).isEqualTo("JAVA");
    assertThat(run.statements()).hasSize(2);
  }

  @Test
  void createOfAUuidModelRunsOnlyTheInsertAndLeavesMissingNullableColumnsNull()
      throws Exception {
    Captured<ApiToken> run = t.capture(() -> token("ci"));
    ApiToken token = run.result();
    assertThat(run.statements()).hasSize(1);
    assertThat(run.statements().getFirst()).startsWith("insert into \"personal_access_tokens\" (");
    assertThat(token.id().version()).isEqualTo(7);
    assertThat(token.name()).isEqualTo("ci");
    assertThat(token.scope()).isEqualTo(TokenScope.READ);
    assertThat(token.rateLimit()).isNull();
    assertThat(token.expiresAt()).isNull();
    assertThat(token.user()).isNull();
    ApiToken stored = t.call(() -> Models.find(ApiToken.class, token.id()));
    assertThat(stored.name()).isEqualTo("ci");
    assertThat(stored.secret()).containsExactly(token.secret());
    assertThat(stored.rateLimit()).isNull();
  }

  @Test
  void createRefusesUnknownColumnsAndALongKeyBeforeAnySql() throws Exception {
    t.run(() -> {
      Captured<Object> unknown = ModelQueryLog.capture(() -> {
        assertThatThrownBy(() -> Models.create(Post.class, Values.of("nope", 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Post has no column 'nope'");
        assertThatThrownBy(() -> Models.create(Post.class, Values.of("user", 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Post has no column 'user'");
        assertThatThrownBy(() -> Models.create(Tag.class, Values.of(Tag_.ID, 9, Tag_.NAME, "x")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'id' is assigned by the database");
        return null;
      });
      assertThat(unknown.statements()).isEmpty();
    });
  }

  @Test
  void createRefusesMissingRequiredColumnsAndWrongTypesBeforeAnySql() throws Exception {
    t.run(() -> {
      Captured<Object> run = ModelQueryLog.capture(() -> {
        assertThatThrownBy(() -> Models.create(Post.class, Values.of(Post_.USER_ID, 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Post: create needs a value for title, status");
        assertThatThrownBy(() -> Models.create(Post.class, Values.of(
            Post_.USER_ID, 1, Post_.TITLE, null, Post_.STATUS, "DRAFT", Post_.VOTES, 0)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'title' cannot be null");
        assertThatThrownBy(() -> Models.create(Post.class, Values.of(
            Post_.USER_ID, "seven", Post_.TITLE, "x", Post_.STATUS, "DRAFT", Post_.VOTES, 0)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'user_id' takes a long, not a String");
        return null;
      });
      assertThat(run.statements()).isEmpty();
      assertThat(Models.query(Post.class).count()).isZero();
    });
  }

  @Test
  void createLeavingADbDefaultToTheDatabaseStillFailsInTheDatabaseForBadValues()
      throws Exception {
    t.run(() -> {
      // Without votes the row is read back, so values are checked by the database alone.
      assertThatThrownBy(() -> Models.create(Post.class, Values.of(
          Post_.USER_ID, 1, Post_.TITLE, null, Post_.STATUS, "DRAFT")))
          .isInstanceOf(QueryException.class);
      assertThat(Models.query(Post.class).count()).isZero();
    });
  }

  @Test
  void createGeneratesATimeOrderedUuidKey() throws Exception {
    t.run(() -> {
      ApiToken first = token("first");
      t.clock.advance(Duration.ofMillis(5));
      ApiToken second = token("second");

      UUID a = first.id();
      UUID b = second.id();
      assertThat(a.version()).isEqualTo(7);
      assertThat(a.variant()).isEqualTo(2);
      assertThat(b.version()).isEqualTo(7);
      assertThat(a.getMostSignificantBits() >>> 16).isEqualTo(ModelTestDb.START.toEpochMilli());
      assertThat((b.getMostSignificantBits() >>> 16) - (a.getMostSignificantBits() >>> 16))
          .isEqualTo(5);
      assertThat(a.toString()).isLessThan(b.toString());
      assertThat(Models.find(ApiToken.class, a).name()).isEqualTo("first");
      assertThat(first.secret()).containsExactly(1, 2);
    });
  }

  @Test
  void createKeepsAGivenUuidKey() throws Exception {
    UUID id = UUID.fromString("01937a1e-7c00-7000-8000-000000000001");
    ApiToken token = t.call(() -> Models.create(ApiToken.class, Values.of(
        ApiToken_.ID, id, ApiToken_.USER_ID, 1, ApiToken_.NAME, "ci",
        ApiToken_.SECRET, new byte[] {1}, ApiToken_.USES, 0, ApiToken_.WEIGHT, 1.0)));
    assertThat(token.id()).isEqualTo(id);
  }

  private static ApiToken token(String name) {
    return Models.create(ApiToken.class, Values.of(
        ApiToken_.USER_ID, 1, ApiToken_.NAME, name, ApiToken_.SECRET, new byte[] {1, 2},
        ApiToken_.USES, 0, ApiToken_.WEIGHT, 0.5, ApiToken_.SCOPE, TokenScope.READ));
  }

  // ---- find ------------------------------------------------------------------------------

  @Test
  void findReturnsTheModelOrNotFound() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      assertThat(Models.find(Post.class, post.id())).isEqualTo(post);
      assertThatThrownBy(() -> Models.find(Post.class, 999)).isInstanceOf(NotFoundException.class);
    });
  }

  @Test
  void findManyReadsTheKeysGivenAndRunsNothingForNone() throws Exception {
    t.run(() -> {
      Post a = post(1, "A");
      post(1, "B");
      Post c = post(1, "C");
      assertThat(Models.findMany(Post.class, List.of(a.id(), c.id(), 999L)))
          .containsExactlyInAnyOrder(a, c);
      Captured<List<Post>> none = ModelQueryLog.capture(() -> Models.findMany(Post.class, List.of()));
      assertThat(none.result()).isEmpty();
      assertThat(none.statements()).isEmpty();
    });
  }

  // ---- update ----------------------------------------------------------------------------

  @Test
  void updateWritesOnlyChangedColumnsAndRefreshesUpdatedAt() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      t.clock.advance(Duration.ofMinutes(1));
      Instant later = NOW.plus(Duration.ofMinutes(1));

      Captured<Post> run = ModelQueryLog.capture(() -> Models.update(post, Values.of(
          Post_.TITLE, "Hello", Post_.USER_ID, 1, Post_.STATUS, "PUBLISHED")));
      Post updated = run.result();

      assertThat(run.statements()).containsExactly("update \"posts\" set \"title\" = ?,"
          + " \"status\" = ?, \"updated_at\" = ? where \"id\" = ?");
      assertThat(updated.title()).isEqualTo("Hello");
      assertThat(updated.status()).isEqualTo(PostStatus.PUBLISHED);
      assertThat(updated.updatedAt()).isEqualTo(later);
      assertThat(updated.createdAt()).isEqualTo(NOW);
      assertThat(Models.refresh(post)).isEqualTo(updated);
    });
  }

  @Test
  void updateWithNothingChangedRunsNoStatementAndReturnsTheSameModel() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      Captured<Post> run = ModelQueryLog.capture(() -> Models.update(post, Values.of(
          Post_.TITLE, "Hi", Post_.USER_ID, 1, Post_.VOTES, 0, Post_.STATUS, "DRAFT",
          Post_.BODY, null)));
      assertThat(run.result()).isSameAs(post);
      assertThat(run.statements()).isEmpty();
    });
  }

  @Test
  void updateKeepsLoadedRelationships() throws Exception {
    t.run(() -> {
      User ada = user("Ada");
      Post post = Models.load(post(ada.id(), "Hi"), "user");
      Post updated = Models.update(post, Values.of(Post_.TITLE, "Hello"));
      assertThat(updated.user()).isEqualTo(ada);
    });
  }

  @Test
  void updateRefusesTheKeyCreatedAtAndUnknownColumns() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      assertThatThrownBy(() -> Models.update(post, Values.of(Post_.ID, 5)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post: 'id' cannot be updated");
      assertThatThrownBy(() -> Models.update(post, Values.of(Post_.CREATED_AT, NOW)))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Models.update(post, Values.of("nope", 1)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no column 'nope'");
    });
  }

  @Test
  void updateOfADeletedRowIsNotFound() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      Models.delete(post);
      assertThatThrownBy(() -> Models.update(post, Values.of(Post_.TITLE, "x")))
          .isInstanceOf(NotFoundException.class);
    });
  }

  @Test
  void updateWithARawValueReadsTheRowBack() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      Post updated = Models.update(post, Values.of(Post_.VOTES, DB.raw("votes + ?", 3)));
      assertThat(updated.votes()).isEqualTo(3);
    });
  }

  // ---- save, increment -------------------------------------------------------------------

  @Test
  void saveWritesEveryColumnAndRefreshesUpdatedAt() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      t.clock.advance(Duration.ofSeconds(30));
      Post changed = Post_.META.with(post, Post_.TITLE, "Saved");

      Captured<Post> run = ModelQueryLog.capture(() -> Models.save(changed));

      assertThat(run.statements()).hasSize(1);
      assertThat(run.result().updatedAt()).isEqualTo(NOW.plusSeconds(30));
      assertThat(run.result().createdAt()).isEqualTo(NOW);
      assertThat(Models.refresh(post)).isEqualTo(run.result());
    });
  }

  @Test
  void saveRefusesAnUnsavedModelAndAGoneRow() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      Post unsaved = Post_.META.with(post, Post_.ID, 0);
      assertThatThrownBy(() -> Models.save(unsaved))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("cannot save a Post that is not saved");
      Models.delete(post);
      assertThatThrownBy(() -> Models.save(post)).isInstanceOf(NotFoundException.class);
    });
  }

  @Test
  void incrementAndDecrementChangeTheColumnInTheDatabaseAndTheModel() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      t.clock.advance(Duration.ofSeconds(1));
      Post up = Models.increment(post, Post_.VOTES, 5);
      assertThat(up.votes()).isEqualTo(5);
      assertThat(up.updatedAt()).isEqualTo(NOW.plusSeconds(1));
      Post down = Models.decrement(Models.increment(up, Post_.VOTES), Post_.VOTES, 2);
      assertThat(down.votes()).isEqualTo(4);
      assertThat(Models.refresh(post).votes()).isEqualTo(4);
      assertThat(Models.decrement(down, Post_.VOTES).votes()).isEqualTo(3);

      User ada = user("Ada");
      assertThat(Models.increment(ada, User_.CREDIT, new BigDecimal("0.25")).credit())
          .isEqualByComparingTo("5.25");
      assertThat(Models.refresh(ada).credit()).isEqualByComparingTo("5.25");
      assertThatThrownBy(() -> Models.increment(post, Post_.TITLE))
          .isInstanceOf(IllegalArgumentException.class);
    });
  }

  // ---- delete, destroy, refresh ----------------------------------------------------------

  @Test
  void deleteRemovesTheRowAndSaysWhetherThereWasOne() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      assertThat(Models.delete(post)).isTrue();
      assertThat(Models.delete(post)).isFalse();
      assertThat(Models.query(Post.class).exists()).isFalse();
    });
  }

  @Test
  void destroyDeletesByKeyAndCountsTheRows() throws Exception {
    t.run(() -> {
      Post a = post(1, "A");
      Post b = post(1, "B");
      post(1, "C");
      assertThat(Models.destroy(Post.class, a.id(), b.id(), 999L)).isEqualTo(2);
      assertThat(Models.destroy(Post.class)).isZero();
      assertThat(Models.query(Post.class).count()).isEqualTo(1);
    });
  }

  @Test
  void refreshRereadsTheRowWithoutRelationships() throws Exception {
    t.run(() -> {
      User ada = user("Ada");
      Post post = Models.load(post(ada.id(), "Hi"), "user", "comments");
      DB.table("posts").update(Values.of(Post_.TITLE, "Changed"));

      Post fresh = Models.refresh(post);
      assertThat(fresh.title()).isEqualTo("Changed");
      assertThat(fresh.user()).isNull();
      assertThat(fresh.comments()).isNull();

      Models.delete(post);
      assertThatThrownBy(() -> Models.refresh(post)).isInstanceOf(NotFoundException.class);
    });
  }

  // ---- firstOrCreate, updateOrCreate -----------------------------------------------------

  @Test
  void firstOrCreateFindsOrCreates() throws Exception {
    t.run(() -> {
      Tag java = Models.firstOrCreate(Tag.class, Values.of(Tag_.NAME, "java"));
      Captured<Tag> again = ModelQueryLog.capture(
          () -> Models.firstOrCreate(Tag.class, Values.of(Tag_.NAME, "java")));
      assertThat(again.result()).isEqualTo(java);
      assertThat(again.statements()).hasSize(1);

      User ada = Models.firstOrCreate(User.class, Values.of(User_.EMAIL, "ada@x.test"),
          Values.of(User_.NAME, "Ada"));
      assertThat(ada.name()).isEqualTo("Ada");
      assertThat(Models.query(Tag.class).count()).isEqualTo(1);
    });
  }

  @Test
  void updateOrCreateUpdatesTheMatchOrCreates() throws Exception {
    t.run(() -> {
      User created = Models.updateOrCreate(User.class, Values.of(User_.EMAIL, "ada@x.test"),
          Values.of(User_.NAME, "Ada"));
      assertThat(created.name()).isEqualTo("Ada");
      User updated = Models.updateOrCreate(User.class, Values.of(User_.EMAIL, "ada@x.test"),
          Values.of(User_.NAME, "Ada L."));
      assertThat(updated.id()).isEqualTo(created.id());
      assertThat(updated.name()).isEqualTo("Ada L.");
      assertThat(Models.query(User.class).count()).isEqualTo(1);
    });
  }

  // ---- is, keys --------------------------------------------------------------------------

  @Test
  void isComparesClassAndKey() throws Exception {
    t.run(() -> {
      Post post = post(1, "Hi");
      Tag tag = Models.create(Tag.class, Values.of(Tag_.NAME, "x"));
      assertThat(Models.is(post, Post_.META.with(post, Post_.TITLE, "Other"))).isTrue();
      assertThat(Models.is(post, post(1, "Two"))).isFalse();
      assertThat(Models.is(post, tag)).isFalse();
      assertThat(Models.is(post, null)).isFalse();
      Post unsaved = Post_.META.with(post, Post_.ID, 0);
      assertThat(Models.is(unsaved, unsaved)).isFalse();
    });
  }

  @Test
  void keysListsTheKeysInOrder() throws Exception {
    t.run(() -> {
      Post a = post(1, "A");
      Post b = post(1, "B");
      assertThat(Models.keys(List.of(b, a))).containsExactly(b.id(), a.id());
    });
  }
}
