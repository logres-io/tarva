package dev.tarva.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.database.Values;
import dev.tarva.database.schema.Schema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

  @Test
  void attachSyncSyncWithoutDetachingAndUpdateExistingPivotWriteAndReadExtraPivotColumns()
      throws Exception {
    t.run(() -> {
      Schema.alter("role_members", table -> {
        table.string("granted_by").nullable();
        table.integer("priority").nullable();
      });

      User cy = Models.find(User.class, 3L);
      Role admin = Models.find(Role.class, 1L);
      Role editor = Models.find(Role.class, 2L);

      // attach single id with Map pivot attributes
      Models.attach(cy, "roles", admin.id(), Map.of("granted_by", "system", "priority", 10));
      // attach model with Values pivot attributes
      Models.attach(cy, "roles", editor, Values.of("granted_by", "ada", "priority", 5));

      List<WithPivot<Role>> afterAttach =
          Models.pivots(cy, "roles", Role.class, "granted_by", "priority");
      assertThat(afterAttach).hasSize(2);
      Map<String, WithPivot<Role>> byName = new LinkedHashMap<>();
      for (WithPivot<Role> wp : afterAttach) {
        byName.put(wp.model().name(), wp);
      }
      assertThat(byName.get("admin").pivotValue("granted_by")).isEqualTo("system");
      assertThat(((Number) byName.get("admin").pivotValue("priority")).intValue()).isEqualTo(10);
      assertThat(byName.get("editor").pivotValue("granted_by")).isEqualTo("ada");
      assertThat(((Number) byName.get("editor").pivotValue("priority")).intValue()).isEqualTo(5);

      // updateExistingPivot updates extra columns on an attached row
      assertThat(
              Models.updateExistingPivot(
                  cy, "roles", admin, Map.of("granted_by", "ceo", "priority", 99)))
          .isEqualTo(1L);
      assertThat(Models.updateExistingPivot(cy, "roles", 999L, Map.of("priority", 1))).isZero();
      assertThat(Models.updateExistingPivot(cy, "roles", admin, Map.of())).isZero();

      List<WithPivot<Role>> afterUpdate =
          Models.pivots(cy, "roles", Role.class, "granted_by", "priority");
      WithPivot<Role> updatedAdmin =
          afterUpdate.stream().filter(wp -> "admin".equals(wp.model().name())).findFirst().orElseThrow();
      assertThat(updatedAdmin.pivotValue("granted_by")).isEqualTo("ceo");
      assertThat(((Number) updatedAdmin.pivotValue("priority")).intValue()).isEqualTo(99);

      // sync with map: keeps & updates admin, detaches editor, attaches new role 3 with pivot cols
      Role viewer = Models.create(Role.class, Values.of(Role_.NAME, "viewer"));
      Map<Object, Map<String, Object>> syncMap = new LinkedHashMap<>();
      syncMap.put(admin.id(), Map.of("granted_by", "sync-op", "priority", 42));
      syncMap.put(viewer, Map.of("granted_by", "auto", "priority", 1));
      Changes synced = Models.sync(cy, "roles", syncMap);
      assertThat(synced.attached()).containsExactly(viewer.id());
      assertThat(synced.detached()).containsExactly(editor.id());

      List<WithPivot<Role>> afterSync =
          Models.pivots(cy, "roles", Role.class, "granted_by", "priority");
      assertThat(afterSync).hasSize(2);
      Map<String, WithPivot<Role>> syncedByName = new LinkedHashMap<>();
      for (WithPivot<Role> wp : afterSync) {
        syncedByName.put(wp.model().name(), wp);
      }
      assertThat(syncedByName.keySet()).containsExactlyInAnyOrder("admin", "viewer");
      assertThat(syncedByName.get("admin").pivotValue("granted_by")).isEqualTo("sync-op");
      assertThat(((Number) syncedByName.get("admin").pivotValue("priority")).intValue())
          .isEqualTo(42);
      assertThat(syncedByName.get("viewer").pivotValue("granted_by")).isEqualTo("auto");
      assertThat(((Number) syncedByName.get("viewer").pivotValue("priority")).intValue())
          .isEqualTo(1);

      // syncWithoutDetaching attaches editor and updates viewer without detaching admin
      Map<Object, Map<String, Object>> addOnly = new LinkedHashMap<>();
      addOnly.put(editor.id(), Map.of("granted_by", "nodetach", "priority", 7));
      addOnly.put(viewer.id(), Map.of("priority", 2));
      Changes added = Models.syncWithoutDetaching(cy, "roles", addOnly);
      assertThat(added.attached()).containsExactly(editor.id());
      assertThat(added.detached()).isEmpty();

      List<WithPivot<Role>> afterNoDetach =
          Models.pivots(cy, "roles", Role.class, "granted_by", "priority");
      assertThat(afterNoDetach).hasSize(3);
      Map<String, WithPivot<Role>> finalByName = new LinkedHashMap<>();
      for (WithPivot<Role> wp : afterNoDetach) {
        finalByName.put(wp.model().name(), wp);
      }
      assertThat(finalByName.get("admin").pivotValue("granted_by")).isEqualTo("sync-op");
      assertThat(finalByName.get("editor").pivotValue("granted_by")).isEqualTo("nodetach");
      assertThat(((Number) finalByName.get("viewer").pivotValue("priority")).intValue())
          .isEqualTo(2);
    });
  }
}
