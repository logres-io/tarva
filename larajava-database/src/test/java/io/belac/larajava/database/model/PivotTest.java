package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.Values;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PivotTest {

  private ModelTestDb t;

  @BeforeEach
  void open() throws Exception {
    t = ModelTestDb.open();
    t.run(Blog::seed);
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static List<Long> tagIds(Post post) {
    return Models.load(post, "tags").tags().stream().map(Tag::id).sorted().toList();
  }

  @Test
  void attachInsertsPivotRowsInOneStatementFromKeysOrModels() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 2);
      Tag unused = Models.find(Tag.class, 3);
      Captured<Object> run = ModelQueryLog.capture(() -> {
        Models.attach(post, "tags", 1, unused);
        return null;
      });
      assertThat(run.statements()).hasSize(1);
      assertThat(run.statements()).containsExactly(
          "insert into \"post_tag\" (\"post_id\", \"tag_id\") values (?, ?), (?, ?)");
      assertThat(tagIds(post)).containsExactly(1L, 3L);

      Captured<Object> none = ModelQueryLog.capture(() -> {
        Models.attach(post, "tags");
        return null;
      });
      assertThat(none.statements()).isEmpty();
    });
  }

  @Test
  void attachWorksThroughARenamedPivot() throws Exception {
    t.run(() -> {
      User cy = Models.find(User.class, 3);
      Models.attach(cy, "roles", 1L, 2L);
      assertThat(Models.load(cy, "roles").roles()).extracting(Role::name)
          .containsExactlyInAnyOrder("admin", "editor");
      Role admin = Models.find(Role.class, 1);
      assertThat(Models.detach(admin, "members", cy)).isEqualTo(1);
      assertThat(Models.load(admin, "members").members()).extracting(User::name)
          .containsExactly("Ada");
    });
  }

  @Test
  void detachRemovesTheGivenRowsOrAll() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      assertThat(Models.detach(post, "tags", 2, 3)).isEqualTo(1);
      assertThat(tagIds(post)).containsExactly(1L);
      assertThat(Models.detach(post, "tags")).isEqualTo(1);
      assertThat(tagIds(post)).isEmpty();
      assertThat(tagIds(Models.find(Post.class, 3))).containsExactly(1L);
    });
  }

  @Test
  void syncMakesThePivotEqualTheSetAndReportsChanges() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      Tag unused = Models.find(Tag.class, 3);

      Captured<Changes> run = ModelQueryLog.capture(
          () -> Models.sync(post, "tags", List.of(unused, 1, 1)));
      assertThat(run.result()).isEqualTo(new Changes(List.of(3L), List.of(2L)));
      assertThat(run.statements()).containsExactly(
          "select \"post_tag\".\"tag_id\" from \"post_tag\" where \"post_tag\".\"post_id\" = ?"
              + " order by \"post_tag\".\"tag_id\" asc",
          "delete from \"post_tag\" where \"post_tag\".\"post_id\" = ?"
              + " and \"post_tag\".\"tag_id\" in (?)",
          "insert into \"post_tag\" (\"post_id\", \"tag_id\") values (?, ?)");
      assertThat(tagIds(post)).containsExactly(1L, 3L);

      Captured<Changes> same = ModelQueryLog.capture(
          () -> Models.sync(post, "tags", List.of(3L, 1L)));
      assertThat(same.result()).isEqualTo(new Changes(List.of(), List.of()));
      assertThat(same.statements()).hasSize(1);

      assertThat(Models.sync(post, "tags", List.of()))
          .isEqualTo(new Changes(List.of(), List.of(1L, 3L)));
      assertThat(tagIds(post)).isEmpty();
      assertThat(Models.sync(post, "tags", List.of(2L)))
          .isEqualTo(new Changes(List.of(2L), List.of()));
    });
  }

  @Test
  void syncRollsBackWhenAStatementFails() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      Models.sync(post, "tags", List.of(1L));
      // The delete of tag 1 runs, then the insert refuses a value it cannot bind.
      assertThatThrownBy(() -> Models.sync(post, "tags", List.of(2L, new Object())))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(tagIds(post)).containsExactly(1L);
    });
  }

  @Test
  void pivotWritesNeedABelongsToManyRelationAndASavedParent() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      assertThatThrownBy(() -> Models.attach(post, "comments", 1))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no belongs-to-many relationship 'comments'");
      assertThatThrownBy(() -> Models.detach(post, "nope"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Models.sync(post, "user", List.of()))
          .isInstanceOf(IllegalArgumentException.class);
      Post unsaved = Post_.META.with(post, Post_.ID, 0);
      assertThatThrownBy(() -> Models.attach(unsaved, "tags", 1))
          .isInstanceOf(IllegalStateException.class);
      Tag created = Models.create(Tag.class, Values.of(Tag_.NAME, "new"));
      Models.attach(post, "tags", created);
      assertThat(tagIds(post)).contains(created.id());
    });
  }
}
