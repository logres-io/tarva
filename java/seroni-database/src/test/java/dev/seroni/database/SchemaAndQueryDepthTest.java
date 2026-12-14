package dev.seroni.database;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.concurrent.Threads;
import dev.seroni.database.pagination.Page;
import dev.seroni.database.pagination.Paginator;
import dev.seroni.database.query.Query;
import dev.seroni.database.query.Sql;
import dev.seroni.database.query.VectorMetric;
import dev.seroni.database.schema.Schema;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SchemaAndQueryDepthTest {

  @Test
  void schemaMorphsChecksGeneratedViewsSqliteChangeAndDumpSql(@TempDir Path dir) {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-13T10:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dir.resolve("depth.db")), threads, clock)) {
      var schema = Schema.on(db);
      schema.create(
          "articles",
          t -> {
            t.id();
            t.string("title");
            t.string("bio");
            t.integer("price");
            t.integer("doubled").storedAs("price * 2");
            t.json("tags");
            t.morphs("author");
            t.check("price_positive", "price >= 0");
            t.fullText("title");
          });

      // SQLite table rebuild via change() makes bio nullable while preserving rows!
      db.table("articles")
          .insert(
              Values.of(
                  "title", "Seroni",
                  "bio", "Java 27",
                  "price", 10,
                  "tags", "[\"java\",\"laravel\"]",
                  "author_type", "User",
                  "author_id", 1L));
      schema.alter("articles", t -> t.string("bio").nullable().change());
      assertThat(schema.columns("articles"))
          .anyMatch(c -> c.name().equals("bio") && c.nullable());

      // View create/query/drop
      schema.createView("cheap_articles", "select id, title from articles where price < 20");
      assertThat(db.select(String.class, "select title from cheap_articles"))
          .containsExactly("Seroni");

      // Dump SQL includes tables & views
      String dump = schema.dumpSql();
      assertThat(dump).contains("CREATE TABLE").contains("cheap_articles");
      schema.dropViewIfExists("cheap_articles");

      // JSON queries, full-text search, insertUsing, insertReturning, joinOn, cursor
      assertThat(db.table("articles").whereJsonContains("tags", "java").count()).isEqualTo(1L);
      assertThat(db.table("articles").whereJsonLength("tags", "=", 2).count()).isEqualTo(1L);
      assertThat(db.table("articles").whereFullText(List.of("title", "bio"), "java 27").count())
          .isEqualTo(1L);

      List<Row> returned =
          db.table("articles")
              .insertReturning(
                  Values.of(
                      "title", "Second",
                      "bio", null,
                      "price", 5,
                      "tags", "[\"sql\"]",
                      "author_type", "User",
                      "author_id", 1L),
                  "id",
                  "title");
      assertThat(returned).hasSize(1);
      assertThat(returned.getFirst().string("title")).isEqualTo("Second");

      schema.create(
          "archive",
          t -> {
            t.string("title");
          });
      long inserted =
          db.table("archive").insertUsing(List.of("title"), db.table("articles").select("title"));
      assertThat(inserted).isEqualTo(2L);

      // joinOn multi-condition
      long joined =
          db.table("articles")
              .joinOn(
                  "archive",
                  j -> j.on("articles.title", "=", "archive.title").where("articles.price", ">", 0))
              .count();
      assertThat(joined).isEqualTo(2L);

      // Cursor stream & outsideTransaction
      List<String> titles = db.cursor(r -> r.string("title"), "select title from articles order by id").toList();
      assertThat(titles).containsExactly("Seroni", "Second");

      // Pagination linksHtml()
      Paginator<String> page = Paginator.of(List.of("a", "b"), 20, Page.of(2, 5)).withPath("/items");
      String html = page.linksHtml().value();
      assertThat(html).contains("<nav aria-label=\"Pagination\">").contains("aria-current=\"page\"");
    }
  }

  @Test
  void generatesPostgresFullTextAndPgvectorSql() {
    Sql ft =
        Query.forDialect(Dialect.POSTGRES, "documents")
            .whereFullText(List.of("title", "body"), "virtual threads")
            .toSql();
    assertThat(ft.sql())
        .contains("to_tsvector('english', coalesce(\"title\", '') || ' ' || coalesce(\"body\", '')) @@ plainto_tsquery('english', ?)");
    assertThat(ft.args()).containsExactly("virtual threads");

    Sql vec =
        Query.forDialect(Dialect.POSTGRES, "embeddings")
            .select("id")
            .selectVectorDistance("vec", new float[] {0.1f, 0.2f}, VectorMetric.COSINE, "distance")
            .orderByVectorDistance("vec", new float[] {0.1f, 0.2f}, VectorMetric.COSINE)
            .limit(5)
            .toSql();
    assertThat(vec.sql())
        .contains("\"vec\" <=> ?::vector as \"distance\"")
        .contains("order by \"vec\" <=> ?::vector asc");
    assertThat(vec.args()).containsExactly("[0.1,0.2]", "[0.1,0.2]", 5);
  }
}
