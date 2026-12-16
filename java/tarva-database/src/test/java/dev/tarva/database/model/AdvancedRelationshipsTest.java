package dev.tarva.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseConfig;
import dev.tarva.database.Values;
import dev.tarva.database.schema.Schema;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AdvancedRelationshipsTest {

  @Test
  void morphToManyProgrammaticApiAttachDetachSyncAndMorphedByMany(@TempDir Path dir)
      throws Exception {
    withTestDb(dir, () -> {
      MorphMap morphs = MorphMap.of(Map.of(
          "article", MediaArticle.class,
          "video", MediaVideo.class));

      MediaArticle a1 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "Java 27"));
      MediaArticle a2 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "SQLite"));
      MediaVideo v1 = Models.create(MediaVideo.class, Values.of(MediaVideo_.TITLE, "Tarva Demo"));

      MediaTag javaTag = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "java"));
      MediaTag dbTag = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "database"));
      MediaTag webTag = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "web"));

      // Attach using explicit relatedPivotKey "tag_id" (and overlapping article id=1 / video id=1)
      Models.attachMorph(
          a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of(javaTag, dbTag));
      Models.attachMorph(
          v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, webTag,
          Map.of("added_by", "alice"));
      Models.attachMorph(
          v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of(javaTag.id()));

      // morphToMany respects morph type isolation (a1.id() == 1 and v1.id() == 1 do not collide!)
      List<MediaTag> a1Tags =
          Models.morphToMany(a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
              .orderBy(MediaTag_.NAME)
              .get();
      assertThat(a1Tags).extracting(MediaTag::name).containsExactly("database", "java");

      List<MediaTag> v1Tags =
          Models.morphToMany(v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
              .orderBy(MediaTag_.NAME)
              .get();
      assertThat(v1Tags).extracting(MediaTag::name).containsExactly("java", "web");

      // morphedByMany inverse lookup
      List<MediaArticle> articlesWithJava =
          Models.morphedByMany(javaTag, MediaArticle.class, "taggable", "taggables", "tag_id", morphs)
              .get();
      assertThat(articlesWithJava).extracting(MediaArticle::id).containsExactly(a1.id());

      List<MediaVideo> videosWithJava =
          Models.morphedByMany(javaTag, MediaVideo.class, "taggable", "taggables", "tag_id", morphs)
              .get();
      assertThat(videosWithJava).extracting(MediaVideo::id).containsExactly(v1.id());

      // Extra pivot attributes read via Models.pivots on @MorphToMany and programmatic morphPivots
      List<WithPivot<MediaTag>> v1Pivots =
          Models.pivots(v1, "tags", MediaTag.class, "added_by");
      assertThat(v1Pivots)
          .anySatisfy(wp -> {
            assertThat(wp.model().name()).isEqualTo("web");
            assertThat(wp.pivotValue("added_by")).isEqualTo("alice");
          });
      List<WithPivot<MediaTag>> v1ProgPivots =
          Models.morphPivots(
              v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, "added_by");
      assertThat(v1ProgPivots)
          .anySatisfy(wp -> {
            assertThat(wp.model().name()).isEqualTo("web");
            assertThat(wp.pivotValue("added_by")).isEqualTo("alice");
          });

      // syncMorph attaches missing & detaches removed without touching MediaVideo rows
      Changes synced = Models.syncMorph(
          a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of(dbTag, webTag));
      assertThat(synced.attached()).containsExactly(webTag.id());
      assertThat(synced.detached()).containsExactly(javaTag.id());
      assertThat(
              Models.morphToMany(a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .orderBy(MediaTag_.NAME)
                  .get())
          .extracting(MediaTag::name)
          .containsExactly("database", "web");
      // Video's java tag is still intact
      assertThat(
              Models.morphToMany(v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .count())
          .isEqualTo(2L);

      // syncMorphWithoutDetaching adds without removing
      Changes addedOnly = Models.syncMorphWithoutDetaching(
          a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of(javaTag));
      assertThat(addedOnly.attached()).containsExactly(javaTag.id());
      assertThat(addedOnly.detached()).isEmpty();
      assertThat(
              Models.morphToMany(a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .count())
          .isEqualTo(3L);

      // detachMorph specific & detachMorph all
      assertThat(
              Models.detachMorph(
                  a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of(dbTag)))
          .isEqualTo(1L);
      assertThat(
              Models.detachMorph(
                  a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs, List.of()))
          .isEqualTo(2L);
      assertThat(
              Models.morphToMany(a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .count())
          .isZero();
      // a2 had no tags; video still has 2 tags
      assertThat(
              Models.morphToMany(a2, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .count())
          .isZero();
      assertThat(
              Models.morphToMany(v1, MediaTag.class, "taggable", "taggables", "tag_id", morphs)
                  .count())
          .isEqualTo(2L);
    });
  }

  @Test
  void declarativeMorphAnnotationsSupportWithWithCountWithExistsWhereHasAndPivots(@TempDir Path dir)
      throws Exception {
    withTestDb(dir, () -> {
      MorphMap morphs = MorphMap.of(Map.of(
          "article", MediaArticle.class,
          "video", MediaVideo.class));

      MediaArticle a1 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "First"));
      MediaArticle a2 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "Second"));
      MediaVideo v1 = Models.create(MediaVideo.class, Values.of(MediaVideo_.TITLE, "Clip"));

      Models.createMorph(a1, MediaImage.class, "imageable", morphs,
          Values.of(MediaImage_.URL, "https://cdn.test/a1.png"));
      Models.createMorph(v1, MediaImage.class, "imageable", morphs,
          Values.of(MediaImage_.URL, "https://cdn.test/v1.png"));

      Models.createMorph(a1, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "Great post"));
      Models.createMorph(a1, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "Very clear"));
      Models.createMorph(v1, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "Nice video"));

      MediaTag t1 = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "orm"));
      MediaTag t2 = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "perf"));

      // Standard Models.attach/sync/updateExistingPivot work on @MorphToMany!
      Models.attach(a1, "tags", t1, Map.of("added_by", "ada"));
      Models.attach(a1, "tags", t2);
      Models.attach(v1, "tags", t2);
      assertThat(Models.updateExistingPivot(a1, "tags", t1, Map.of("added_by", "grace")))
          .isEqualTo(1L);

      // Eager load @MorphOne + @MorphMany + @MorphToMany + @Count + @Exists in minimal SQL queries
      Captured<List<MediaArticle>> captured = ModelQueryLog.capture(() ->
          Models.query(MediaArticle.class)
              .orderBy(MediaArticle_.ID)
              .with("cover", "comments", "tags")
              .withCount("comments", "tags")
              .withExists("tags")
              .get());

      // 1 base + 3 eager loads + 2 counts + 1 exists = 7 queries total regardless of parent count
      assertThat(captured.statements()).hasSize(7);
      List<MediaArticle> loaded = captured.result();
      assertThat(loaded).hasSize(2);

      MediaArticle first = loaded.get(0);
      assertThat(first.cover()).isNotNull();
      assertThat(first.cover().url()).isEqualTo("https://cdn.test/a1.png");
      assertThat(first.comments()).extracting(MorphComment::body)
          .containsExactlyInAnyOrder("Great post", "Very clear");
      assertThat(first.tags()).extracting(MediaTag::name)
          .containsExactlyInAnyOrder("orm", "perf");
      assertThat(first.commentsCount()).isEqualTo(2);
      assertThat(first.tagsCount()).isEqualTo(2);
      assertThat(first.hasTags()).isTrue();

      MediaArticle second = loaded.get(1);
      assertThat(second.cover()).isNull();
      assertThat(second.comments()).isEmpty();
      assertThat(second.tags()).isEmpty();
      assertThat(second.commentsCount()).isZero();
      assertThat(second.tagsCount()).isZero();
      assertThat(second.hasTags()).isFalse();

      // whereHas / doesntHave / whereRelation on @MorphOne, @MorphMany, @MorphToMany
      assertThat(Models.query(MediaArticle.class).has("cover").get())
          .extracting(MediaArticle::id).containsExactly(a1.id());
      assertThat(Models.query(MediaArticle.class).doesntHave("comments").get())
          .extracting(MediaArticle::id).containsExactly(a2.id());
      assertThat(Models.query(MediaArticle.class).whereRelation("tags", MediaTag_.NAME, "orm").get())
          .extracting(MediaArticle::id).containsExactly(a1.id());
      assertThat(Models.query(MediaArticle.class)
          .whereHas("comments", q -> q.whereLike(MorphComment_.BODY, "%video%"))
          .get())
          .isEmpty();

      // Video only sees its own thumbnail/comment/tag (even though v1.id() == a1.id() == 1)
      MediaVideo loadedVideo = Models.query(MediaVideo.class)
          .with("thumbnail", "comments", "tags")
          .withCount("tags")
          .find(v1.id());
      assertThat(loadedVideo.thumbnail().url()).isEqualTo("https://cdn.test/v1.png");
      assertThat(loadedVideo.comments()).extracting(MorphComment::body).containsExactly("Nice video");
      assertThat(loadedVideo.tags()).extracting(MediaTag::name).containsExactly("perf");
      assertThat(loadedVideo.tagsCount()).isEqualTo(1);

      // Models.related works on @MorphMany and @MorphToMany
      assertThat(Models.related(a1, "comments", MorphComment.class).count()).isEqualTo(2L);
      assertThat(Models.related(a1, "tags", MediaTag.class).count()).isEqualTo(2L);
    });
  }

  @Test
  void declarativeHasThroughAnnotationsSupportWithWithCountWithSumWithExistsAndWhereHas(
      @TempDir Path dir) throws Exception {
    withTestDb(dir, () -> {
      OrgCountry us = Models.create(OrgCountry.class, Values.of(OrgCountry_.NAME, "US"));
      OrgCountry de = Models.create(OrgCountry.class, Values.of(OrgCountry_.NAME, "DE"));
      OrgCountry jp = Models.create(OrgCountry.class, Values.of(OrgCountry_.NAME, "JP"));

      OrgTeam core = Models.create(
          OrgTeam.class, Values.of(OrgTeam_.COUNTRY_ID, us.id(), OrgTeam_.NAME, "Core"));
      OrgTeam edge = Models.create(
          OrgTeam.class, Values.of(OrgTeam_.COUNTRY_ID, us.id(), OrgTeam_.NAME, "Edge"));
      OrgTeam eu = Models.create(
          OrgTeam.class, Values.of(OrgTeam_.COUNTRY_ID, de.id(), OrgTeam_.NAME, "EU"));

      Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, core.id(), OrgDeployment_.SHA, "aaa",
              OrgDeployment_.DURATION_MS, 100L));
      Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, edge.id(), OrgDeployment_.SHA, "bbb",
              OrgDeployment_.DURATION_MS, 250L));
      Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, eu.id(), OrgDeployment_.SHA, "ccc",
              OrgDeployment_.DURATION_MS, 80L));

      Captured<List<OrgCountry>> captured = ModelQueryLog.capture(() ->
          Models.query(OrgCountry.class)
              .orderBy(OrgCountry_.ID)
              .with("deployments", "firstDeployment")
              .withQuery("deployments", q -> q.orderBy(OrgDeployment_.SHA))
              .withCount("deployments")
              .withSum("deployments", OrgDeployment_.DURATION_MS)
              .withExists("deployments")
              .get());

      // 1 base + 2 eager loads + 1 count + 1 sum + 1 exists = 6 queries for 3 countries
      assertThat(captured.statements()).hasSize(6);
      List<OrgCountry> countries = captured.result();
      assertThat(countries).hasSize(3);

      OrgCountry usLoaded = countries.get(0);
      assertThat(usLoaded.deployments()).extracting(OrgDeployment::sha)
          .containsExactly("aaa", "bbb");
      assertThat(usLoaded.firstDeployment()).isNotNull();
      assertThat(usLoaded.deploymentsCount()).isEqualTo(2);
      assertThat(usLoaded.totalDurationMs()).isEqualTo(350L);
      assertThat(usLoaded.hasDeployments()).isTrue();

      OrgCountry deLoaded = countries.get(1);
      assertThat(deLoaded.deployments()).extracting(OrgDeployment::sha).containsExactly("ccc");
      assertThat(deLoaded.deploymentsCount()).isEqualTo(1);
      assertThat(deLoaded.totalDurationMs()).isEqualTo(80L);
      assertThat(deLoaded.hasDeployments()).isTrue();

      OrgCountry jpLoaded = countries.get(2);
      assertThat(jpLoaded.deployments()).isEmpty();
      assertThat(jpLoaded.firstDeployment()).isNull();
      assertThat(jpLoaded.deploymentsCount()).isZero();
      assertThat(jpLoaded.totalDurationMs()).isNull();
      assertThat(jpLoaded.hasDeployments()).isFalse();

      // has / doesntHave / whereHas / whereRelation on @HasManyThrough
      assertThat(Models.query(OrgCountry.class).has("deployments", ">=", 2).get())
          .extracting(OrgCountry::name).containsExactly("US");
      assertThat(Models.query(OrgCountry.class).doesntHave("deployments").get())
          .extracting(OrgCountry::name).containsExactly("JP");
      assertThat(Models.query(OrgCountry.class)
          .whereHas("deployments", q -> q.whereGt(OrgDeployment_.DURATION_MS, 200L))
          .get())
          .extracting(OrgCountry::name).containsExactly("US");

      // Models.related on @HasManyThrough
      assertThat(Models.related(us, "deployments", OrgDeployment.class).count()).isEqualTo(2L);
    });
  }

  @Test
  void batchEagerLoadHelpersRunOneQueryPerBatchWithZeroNPlusOne(@TempDir Path dir)
      throws Exception {
    withTestDb(dir, () -> {
      MorphMap morphs = MorphMap.of(Map.of("article", MediaArticle.class));

      MediaArticle a1 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "A1"));
      MediaArticle a2 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "A2"));
      MediaArticle a3 = Models.create(MediaArticle.class, Values.of(MediaArticle_.TITLE, "A3"));

      Models.createMorph(a1, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "c1"));
      Models.createMorph(a1, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "c2"));
      Models.createMorph(a2, MorphComment.class, "commentable", morphs,
          Values.of(MorphComment_.BODY, "c3"));

      MediaTag t1 = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "alpha"));
      MediaTag t2 = Models.create(MediaTag.class, Values.of(MediaTag_.NAME, "beta"));
      Models.attachMorph(a1, MediaTag.class, "taggable", "taggables", "tag_id", morphs,
          List.of(t1, t2));
      Models.attachMorph(a2, MediaTag.class, "taggable", "taggables", "tag_id", morphs,
          List.of(t2));

      List<MediaArticle> articles = List.of(a1, a2, a3);

      // 1 query for loadMorphMany across 3 parents
      Captured<Map<Object, List<MorphComment>>> morphMany = ModelQueryLog.capture(() ->
          Models.loadMorphMany(
              articles, MorphComment.class, "commentable", morphs,
              q -> q.orderBy(MorphComment_.BODY)));
      assertThat(morphMany.statements()).hasSize(1);
      assertThat(morphMany.result().get(a1.id())).extracting(MorphComment::body)
          .containsExactly("c1", "c2");
      assertThat(morphMany.result().get(a2.id())).extracting(MorphComment::body)
          .containsExactly("c3");
      assertThat(morphMany.result().get(a3.id())).isEmpty();

      // 1 query for loadMorphOne across 3 parents
      Captured<Map<Object, MorphComment>> morphOne = ModelQueryLog.capture(() ->
          Models.loadMorphOne(articles, MorphComment.class, "commentable", morphs));
      assertThat(morphOne.statements()).hasSize(1);
      assertThat(morphOne.result()).containsKeys(a1.id(), a2.id()).doesNotContainKey(a3.id());

      // 1 query for loadMorphToMany across 3 parents
      Captured<Map<Object, List<MediaTag>>> morphToMany = ModelQueryLog.capture(() ->
          Models.loadMorphToMany(
              articles, MediaTag.class, "taggable", "taggables", "tag_id", morphs,
              q -> q.orderBy(MediaTag_.NAME)));
      assertThat(morphToMany.statements()).hasSize(1);
      assertThat(morphToMany.result().get(a1.id())).extracting(MediaTag::name)
          .containsExactly("alpha", "beta");
      assertThat(morphToMany.result().get(a2.id())).extracting(MediaTag::name)
          .containsExactly("beta");
      assertThat(morphToMany.result().get(a3.id())).isEmpty();

      // 1 query for loadHasManyThrough & loadHasOneThrough & loadLatestOfMany & loadOldestOfMany
      OrgCountry us = Models.create(OrgCountry.class, Values.of(OrgCountry_.NAME, "US"));
      OrgCountry de = Models.create(OrgCountry.class, Values.of(OrgCountry_.NAME, "DE"));
      OrgTeam tUs = Models.create(
          OrgTeam.class, Values.of(OrgTeam_.COUNTRY_ID, us.id(), OrgTeam_.NAME, "Core"));
      OrgTeam tDe = Models.create(
          OrgTeam.class, Values.of(OrgTeam_.COUNTRY_ID, de.id(), OrgTeam_.NAME, "EU"));
      OrgDeployment d1 = Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, tUs.id(), OrgDeployment_.SHA, "d1",
              OrgDeployment_.DURATION_MS, 50L));
      OrgDeployment d2 = Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, tUs.id(), OrgDeployment_.SHA, "d2",
              OrgDeployment_.DURATION_MS, 400L));
      OrgDeployment d3 = Models.create(OrgDeployment.class,
          Values.of(OrgDeployment_.TEAM_ID, tDe.id(), OrgDeployment_.SHA, "d3",
              OrgDeployment_.DURATION_MS, 120L));

      Captured<Map<Object, List<OrgDeployment>>> throughMany = ModelQueryLog.capture(() ->
          Models.loadHasManyThrough(
              List.of(us, de), OrgDeployment.class, OrgTeam.class, "country_id", "team_id",
              q -> q.orderBy(OrgDeployment_.DURATION_MS)));
      assertThat(throughMany.statements()).hasSize(1);
      assertThat(throughMany.result().get(us.id())).extracting(OrgDeployment::sha)
          .containsExactly("d1", "d2");
      assertThat(throughMany.result().get(de.id())).extracting(OrgDeployment::sha)
          .containsExactly("d3");

      Captured<Map<Object, OrgDeployment>> throughOne = ModelQueryLog.capture(() ->
          Models.loadHasOneThrough(
              List.of(us, de), OrgDeployment.class, OrgTeam.class, "country_id", "team_id"));
      assertThat(throughOne.statements()).hasSize(1);
      assertThat(throughOne.result()).containsKeys(us.id(), de.id());

      Captured<Map<Object, OrgDeployment>> latest = ModelQueryLog.capture(() ->
          Models.loadLatestOfMany(
              List.of(tUs, tDe), OrgDeployment.class, OrgDeployment_.TEAM_ID,
              OrgDeployment_.DURATION_MS));
      assertThat(latest.statements()).hasSize(1);
      assertThat(latest.result().get(tUs.id()).id()).isEqualTo(d2.id());
      assertThat(latest.result().get(tDe.id()).id()).isEqualTo(d3.id());

      Captured<Map<Object, OrgDeployment>> oldest = ModelQueryLog.capture(() ->
          Models.loadOldestOfMany(
              List.of(tUs, tDe), OrgDeployment.class, OrgDeployment_.TEAM_ID,
              OrgDeployment_.DURATION_MS));
      assertThat(oldest.statements()).hasSize(1);
      assertThat(oldest.result().get(tUs.id()).id()).isEqualTo(d1.id());
      assertThat(oldest.result().get(tDe.id()).id()).isEqualTo(d3.id());
    });
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  private static void withTestDb(Path dir, ThrowingRunnable body) throws Exception {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-16T12:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db = Database.open(
            DatabaseConfig.of("sqlite:" + dir.resolve("adv_rel.db")), threads, clock)) {
      DB.using(db, () -> {
        Schema.create("media_tags", t -> {
          t.id();
          t.string("name");
        });
        Schema.create("media_images", t -> {
          t.id();
          t.morphs("imageable");
          t.string("url");
        });
        Schema.create("morph_comments", t -> {
          t.id();
          t.morphs("commentable");
          t.string("body");
        });
        Schema.create("media_articles", t -> {
          t.id();
          t.string("title");
        });
        Schema.create("media_videos", t -> {
          t.id();
          t.string("title");
        });
        Schema.create("taggables", t -> {
          t.morphs("taggable");
          t.bigInteger("tag_id");
          t.string("added_by").nullable();
        });
        Schema.create("org_countries", t -> {
          t.id();
          t.string("name");
        });
        Schema.create("org_teams", t -> {
          t.id();
          t.bigInteger("country_id");
          t.string("name");
        });
        Schema.create("org_deployments", t -> {
          t.id();
          t.bigInteger("team_id");
          t.string("sha");
          t.bigInteger("duration_ms");
        });
        body.run();
        return null;
      });
    }
  }
}
