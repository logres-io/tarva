package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RowMappingTest {

  private static final Instant AT = Instant.parse("2026-12-11T09:30:00Z");

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
    db = test.db();
    db.unprepared("""
        create table posts (
          id integer primary key, title text not null, votes integer, body text, created_at text
        )""");
    db.exec("insert into posts values (1, 'Hello', 3, null, ?), (2, 'World', null, 'text', ?)",
        AT, AT);
  }

  @AfterEach
  void close() {
    test.close();
  }

  @Test
  void mapsRecordComponentsToSnakeCaseColumnsIgnoringExtras() {
    List<Post> posts = db.select(Post.class,
        "select 'ignored' as extra, * from posts where id = 1");

    assertThat(posts).containsExactly(new Post(1, "Hello", 3, null, AT));
  }

  @Test
  void columnAnnotationOverridesTheName() {
    assertThat(db.select(RenamedPost.class, "select id, title from posts order by id"))
        .containsExactly(new RenamedPost(1, "Hello"), new RenamedPost(2, "World"));
  }

  @Test
  void optionalComponentsAcceptNull() {
    assertThat(db.select(OptionalBodyPost.class, "select id, body from posts order by id"))
        .containsExactly(
            new OptionalBodyPost(1, Optional.empty()), new OptionalBodyPost(2, Optional.of("text")));
  }

  @Test
  void aNullForAComponentThatIsNotNullableNamesTheColumn() {
    assertThatThrownBy(() -> db.select(StrictBodyPost.class, "select id, body from posts"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'body'")
        .hasMessageContaining("StrictBodyPost.body");
  }

  @Test
  void aPrimitiveNeverAcceptsNull() {
    assertThatThrownBy(() -> db.select(Post.class, "select * from posts where id = 2"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'votes'");
  }

  @Test
  void aMissingColumnNamesTheRecordAndColumn() {
    assertThatThrownBy(() -> db.select(MissingColumnPost.class, "select * from posts"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("MissingColumnPost")
        .hasMessageContaining("'subtitle'");
  }

  @Test
  void mapsScalarTypesFromTheFirstColumn() {
    assertThat(db.select(String.class, "select title from posts order by id"))
        .containsExactly("Hello", "World");
    assertThat(db.selectOne(Long.class, "select count(*) from posts")).isEqualTo(2L);
    assertThat(db.selectOne(Integer.class, "select max(id) from posts")).isEqualTo(2);
    assertThat(db.selectOne(Boolean.class, "select 1")).isTrue();
    assertThat(db.selectOne(BigDecimal.class, "select '10.25'")).isEqualByComparingTo("10.25");
    assertThat(db.selectOne(Instant.class, "select created_at from posts limit 1")).isEqualTo(AT);
    assertThat(db.selectOne(Mood.class, "select 'HAPPY'")).isEqualTo(Mood.HAPPY);
    UUID id = UUID.randomUUID();
    assertThat(db.selectOne(UUID.class, "select ?", id)).isEqualTo(id);
  }

  @Test
  void aNullScalarIsAnErrorButAMapperCanReadIt() {
    assertThatThrownBy(() -> db.selectOne(Long.class, "select body from posts where id = 1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("NULL");
    Long max = db.selectOne(row -> row.get(0, Long.class), "select max(votes) from posts where id = 2");
    assertThat(max).isNull();
  }

  @Test
  void rowClassGivesDetachedRowsThatOutliveTheQuery() {
    List<Row> rows = db.select(Row.class, "select id, title from posts order by id");

    assertThat(rows).hasSize(2);
    assertThat(rows.get(0).string("title")).isEqualTo("Hello");
    assertThat(rows.get(1).longValue("id")).isEqualTo(2);
    assertThat(rows.get(1).detach()).isSameAs(rows.get(1));
  }

  @Test
  void readsByIndexAsByName() {
    List<String> read = db.select(row -> {
      int id = row.columnIndex("id");
      int votes = row.columnIndex("votes");
      return row.longValue(id) + " " + row.intValue(id) + " " + row.doubleValue(id) + " "
          + row.bool(id) + " " + row.longOrNull(votes) + " " + row.intOrNull(votes) + " "
          + row.doubleOrNull(votes) + " " + row.boolOrNull(votes) + " " + row.string(1) + " "
          + row.stringOrNull(3) + " " + row.instant(4) + " " + row.isNull(3);
    }, "select id, title, votes, body, created_at from posts order by id");

    assertThat(read).containsExactly(
        "1 1 1.0 true 3 3 3.0 true Hello null 2026-12-11T09:30:00Z true",
        "2 2 2.0 true null null null null World text 2026-12-11T09:30:00Z false");
  }

  @Test
  void indexReadsRefuseNullsAndBadIndexes() {
    assertThatThrownBy(() -> db.select(row -> row.longValue(0), "select votes from posts"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("column 'votes' is NULL");
    assertThatThrownBy(() -> db.select(row -> row.bool(0), "select body from posts where id = 1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("column 'body' is NULL");
    assertThatThrownBy(() -> db.select(row -> row.intValue(0), "select 5000000000 as big"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("column 'big' cannot be read as Integer");
    assertThatThrownBy(() -> db.select(row -> row.longValue(0), "select 'abc' as word"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("column 'word' cannot be read as Long");
    assertThatThrownBy(() -> db.select(row -> row.string(5), "select title from posts"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("out of range");
    assertThat(db.select(row -> row.enumValue(0, Mood.class), "select 'HAPPY'"))
        .containsExactly(Mood.HAPPY);
    assertThat(db.select(row -> row.doubleValue(0), "select 2.5")).containsExactly(2.5);
    assertThat(db.select(row -> row.longValue(0), "select '42'")).containsExactly(42L);
  }

  @Test
  void aRowMapperSeesEachRow() {
    assertThat(db.select(row -> row.string("title") + "!", "select title from posts order by id"))
        .containsExactly("Hello!", "World!");
  }

  @Test
  void resolvesEachClassOnce() {
    assertThat(RowMapper.of(Post.class)).isSameAs(RowMapper.of(Post.class));
    assertThat(RowMapper.of(String.class)).isSameAs(RowMapper.of(String.class));
  }

  @Test
  void refusesClassesItCannotMap() {
    assertThatThrownBy(() -> db.select(Thread.class, "select 1"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("java.lang.Thread");
  }

  @Test
  void turnsComponentNamesIntoSnakeCase() {
    assertThat(RecordMapper.snakeCase("createdAt")).isEqualTo("created_at");
    assertThat(RecordMapper.snakeCase("userId")).isEqualTo("user_id");
    assertThat(RecordMapper.snakeCase("userID")).isEqualTo("user_id");
    assertThat(RecordMapper.snakeCase("httpURLValue")).isEqualTo("http_url_value");
    assertThat(RecordMapper.snakeCase("id")).isEqualTo("id");
  }
}
