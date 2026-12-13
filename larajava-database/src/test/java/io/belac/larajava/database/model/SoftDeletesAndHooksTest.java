package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.event.EventDispatcher;
import io.belac.larajava.event.EventFake;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SoftDeletesAndHooksTest {

  private static final Instant START = Instant.parse("2026-12-13T09:00:00Z");

  private static Application openApp(Path dir, MutableClock clock) throws Exception {
    String url = "sqlite:" + dir.resolve("soft.db").toAbsolutePath();
    Application app = Application.configure(Env.of(Map.of("DATABASE_URL", url)))
        .withThreads(Threads.create(1))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(EventDispatcher.KEY, EventDispatcher::boot)
        .build();
    app.call(() -> {
      Schema.create("soft_articles", t -> {
        t.id();
        t.string("title");
        t.timestamp("deleted_at").nullable();
        t.timestamp("created_at");
        t.timestamp("updated_at");
      });
      Schema.create("soft_notes", t -> {
        t.id();
        t.bigInteger("article_id");
        t.string("body");
        t.timestamp("deleted_at").nullable();
      });
      return null;
    });
    return app;
  }

  @Test
  void softDeleteScopingRestoreAndForceDelete(@TempDir Path dir) throws Exception {
    MutableClock clock = new MutableClock(START);
    try (Application app = openApp(dir, clock)) {
      app.call(() -> {
        SoftArticle a = Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "First"));
        SoftArticle b = Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "Second"));
        assertThat(Models.trashed(a)).isFalse();

        clock.advance(Duration.ofSeconds(10));
        assertThat(Models.delete(a)).isTrue();
        assertThat(Models.delete(a)).isFalse(); // already soft-deleted

        assertThatThrownBy(() -> Models.find(SoftArticle.class, a.id()))
            .isInstanceOf(NotFoundException.class);
        assertThat(Models.query(SoftArticle.class).get()).extracting(SoftArticle::id).containsExactly(b.id());
        assertThat(Models.query(SoftArticle.class).withTrashed().orderBy(SoftArticle_.ID).get())
            .extracting(SoftArticle::id).containsExactly(a.id(), b.id());
        List<SoftArticle> only = Models.query(SoftArticle.class).onlyTrashed().get();
        assertThat(only).hasSize(1);
        assertThat(Models.trashed(only.getFirst())).isTrue();
        assertThat(only.getFirst().deletedAt()).isEqualTo(START.plusSeconds(10));

        // Restore single model
        clock.advance(Duration.ofSeconds(5));
        SoftArticle restored = Models.restore(only.getFirst());
        assertThat(Models.trashed(restored)).isFalse();
        assertThat(restored.deletedAt()).isNull();
        assertThat(Models.find(SoftArticle.class, a.id()).title()).isEqualTo("First");

        // Query delete + restore + forceDelete
        assertThat(Models.query(SoftArticle.class).whereEq(SoftArticle_.ID, a.id()).delete()).isEqualTo(1);
        assertThat(Models.query(SoftArticle.class).count()).isEqualTo(1);
        assertThat(Models.query(SoftArticle.class).whereEq(SoftArticle_.ID, a.id()).restore()).isEqualTo(1);
        assertThat(Models.query(SoftArticle.class).count()).isEqualTo(2);

        // destroy soft-deletes, forceDestroy / forceDelete hard-deletes
        assertThat(Models.destroy(SoftArticle.class, a.id())).isEqualTo(1);
        assertThat(Models.query(SoftArticle.class).withTrashed().count()).isEqualTo(2);
        assertThat(Models.forceDelete(a)).isTrue();
        assertThat(Models.query(SoftArticle.class).withTrashed().count()).isEqualTo(1);
        assertThat(Models.forceDestroy(SoftArticle.class, b.id())).isEqualTo(1);
        assertThat(Models.query(SoftArticle.class).withTrashed().count()).isZero();
        return null;
      });
    }
  }

  @Test
  void eagerLoadingAndWithCountRespectSoftDeletesOnRelatedModels(@TempDir Path dir) throws Exception {
    MutableClock clock = new MutableClock(START);
    try (Application app = openApp(dir, clock)) {
      app.call(() -> {
        SoftArticle a = Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "Post"));
        SoftNote n1 = Models.create(SoftNote.class, Values.of(SoftNote_.ARTICLE_ID, a.id(), SoftNote_.BODY, "keep"));
        SoftNote n2 = Models.create(SoftNote.class, Values.of(SoftNote_.ARTICLE_ID, a.id(), SoftNote_.BODY, "trash"));
        Models.delete(n2);

        SoftArticle loaded = Models.query(SoftArticle.class)
            .with("notes")
            .withCount("notes")
            .find(a.id());
        assertThat(loaded.notes()).extracting(SoftNote::id).containsExactly(n1.id());
        assertThat(loaded.notesCount()).isEqualTo(1);

        SoftArticle loadedAll = Models.query(SoftArticle.class)
            .withQuery("notes", q -> q.withTrashed())
            .find(a.id());
        assertThat(loadedAll.notes()).extracting(SoftNote::id).containsExactlyInAnyOrder(n1.id(), n2.id());
        return null;
      });
    }
  }

  @Test
  void observersTransformValuesVetoDeletesAndRespectWithoutEvents(@TempDir Path dir) throws Exception {
    MutableClock clock = new MutableClock(START);
    try (Application app = openApp(dir, clock)) {
      app.call(() -> {
        RecordingArticleObserver obs = new RecordingArticleObserver();
        obs.normalizeTitle = true;
        Models.observe(SoftArticle.class, obs);

        EventFake fake = EventFake.on(app);

        SoftArticle created = Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "  Hello  "));
        assertThat(created.title()).isEqualTo("Hello");
        assertThat(obs.log).containsExactly("creating", "saving:new", "created:" + created.id(), "saved:" + created.id());
        obs.log.clear();

        SoftArticle updated = Models.update(created, Values.of(SoftArticle_.TITLE, "World"));
        assertThat(obs.log).containsExactly(
            "updating:" + created.id(),
            "saving:" + created.id(),
            "updated:Hello->World",
            "saved:" + created.id());
        obs.log.clear();

        // Veto delete
        obs.blockDelete = true;
        assertThatThrownBy(() -> Models.delete(updated)).hasMessageContaining("delete vetoed");
        assertThat(Models.find(SoftArticle.class, updated.id()).title()).isEqualTo("World");
        obs.blockDelete = false;
        obs.log.clear();

        // Delete -> restore -> forceDelete
        Models.delete(updated);
        SoftArticle trashed = Models.query(SoftArticle.class).onlyTrashed().find(updated.id());
        SoftArticle restored = Models.restore(trashed);
        Models.forceDelete(restored);
        assertThat(obs.log).containsExactly(
            "deleting:" + updated.id(), "deleted:" + updated.id(),
            "restoring:" + updated.id(), "restored:" + updated.id(),
            "forceDeleting:" + updated.id(), "forceDeleted:" + updated.id());

        // EventDispatcher received all 5 ModelEvents
        assertThat(fake.dispatched(ModelCreated.class)).hasSize(1);
        assertThat(fake.dispatched(ModelUpdated.class)).hasSize(1);
        assertThat(fake.dispatched(ModelDeleted.class)).hasSize(1);
        assertThat(fake.dispatched(ModelRestored.class)).hasSize(1);
        assertThat(fake.dispatched(ModelForceDeleted.class)).hasSize(1);

        // withoutEvents suppresses both observers and events
        obs.log.clear();
        SoftArticle silent = Models.withoutEvents(
            () -> Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "  Raw  ")));
        assertThat(silent.title()).isEqualTo("  Raw  ");
        assertThat(obs.log).isEmpty();
        assertThat(fake.dispatched(ModelCreated.class)).hasSize(1);

        // Events inside rolled-back transaction are discarded (AfterCommit)
        try {
          DB.transaction(() -> {
            Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "Rollback"));
            throw new IllegalStateException("boom");
          });
        } catch (IllegalStateException ignored) {
        }
        assertThat(fake.dispatched(ModelCreated.class)).hasSize(1);
        return null;
      });
    }
  }
}
