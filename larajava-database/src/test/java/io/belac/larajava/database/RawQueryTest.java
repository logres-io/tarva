package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.http.HttpException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RawQueryTest {

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
    db = test.db();
    db.unprepared("""
        create table posts (
          id integer primary key autoincrement,
          title text not null,
          votes integer not null default 0,
          body text,
          created_at text not null
        );
        create table typed (
          text text, big_number integer, small_number integer, ratio real, flag integer,
          amount numeric, at text, day text, local_at text, clock text, uuid text, blob blob,
          mood text, missing text
        );
        """);
  }

  @AfterEach
  void close() {
    test.close();
  }

  private long insertPost(String title, int votes) {
    return db.exec(
            "insert into posts (title, votes, created_at) values (?, ?, ?)",
            title, votes, Instant.parse("2026-12-11T09:30:00Z"))
        .lastInsertId();
  }

  @Test
  void roundTripsEveryBindableType() {
    Instant at = Instant.parse("2026-12-11T09:30:00.123456789Z");
    UUID uuid = UUID.randomUUID();
    byte[] blob = {0, 1, 2, (byte) 255};

    db.exec("insert into typed values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        "héllo", 9_000_000_000L, 42, 0.25, true, new BigDecimal("12.5"), at,
        LocalDate.of(2026, 12, 11), LocalDateTime.of(2026, 12, 11, 9, 30, 15, 500_000_000),
        LocalTime.of(23, 59, 1), uuid, blob, Mood.GRUMPY, null);
    TypedRow row = db.selectOne(TypedRow.class, "select * from typed");

    assertThat(row.text()).isEqualTo("héllo");
    assertThat(row.bigNumber()).isEqualTo(9_000_000_000L);
    assertThat(row.smallNumber()).isEqualTo(42);
    assertThat(row.ratio()).isEqualTo(0.25);
    assertThat(row.flag()).isTrue();
    assertThat(row.amount()).isEqualByComparingTo("12.5");
    assertThat(row.at()).isEqualTo(Instant.parse("2026-12-11T09:30:00.123456Z"));
    assertThat(row.day()).isEqualTo(LocalDate.of(2026, 12, 11));
    assertThat(row.localAt()).isEqualTo(LocalDateTime.of(2026, 12, 11, 9, 30, 15, 500_000_000));
    assertThat(row.clock()).isEqualTo(LocalTime.of(23, 59, 1));
    assertThat(row.uuid()).isEqualTo(uuid);
    assertThat(row.blob()).containsExactly(blob);
    assertThat(row.mood()).isEqualTo(Mood.GRUMPY);
    assertThat(row.missing()).isNull();
  }

  @Test
  void storesInstantsAsUtcTextWithMicroseconds() {
    db.exec("insert into typed (at) values (?)", Instant.parse("2026-12-11T09:30:00Z"));

    assertThat(db.selectOne(String.class, "select at from typed"))
        .isEqualTo("2026-12-11T09:30:00.000000Z");
    assertThat(db.selectOne(Instant.class, "select '2026-12-11 09:30:00'"))
        .isEqualTo(Instant.parse("2026-12-11T09:30:00Z"));
  }

  @Test
  void bindsOtherNumbersAndShortValues() {
    assertThat(db.selectOne(Long.class, "select ? + ?", new AtomicLong(40), (short) 2)).isEqualTo(42L);
    assertThat(db.selectOne(Boolean.class, "select ?", false)).isFalse();
  }

  @Test
  void refusesValuesThatCannotBeBoundNamingTheType() {
    assertThatThrownBy(() -> db.select(Long.class, "select ?", new ArrayList<>()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("java.util.ArrayList");
    assertThatThrownBy(() -> db.select(Long.class, "select ?", DB.raw("1")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Raw");
  }

  @Test
  void expandsInToOnePlaceholderPerItem() {
    long a = insertPost("a", 1);
    insertPost("b", 2);
    long c = insertPost("c", 3);

    List<String> titles = db.select(
        String.class,
        "select title from posts where id in (?) and title != '?' and votes > ? order by id",
        DB.in(List.of(a, c)), 0);

    assertThat(titles).containsExactly("a", "c");
    assertThat(db.select(Long.class, "select id from posts where title in (?)", DB.in(Set.of("b"))))
        .hasSize(1);
    assertThatThrownBy(() -> db.select(Long.class, "select ? where 1 in (?)", 1, DB.in(List.of(1)), 2))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("placeholders");
  }

  @Test
  void selectReturnsAnEmptyListWhenNothingMatches() {
    assertThat(db.select(Post.class, "select * from posts")).isEmpty();
  }

  @Test
  void selectOneThrowsNotFoundAsA404() {
    assertThatThrownBy(() -> db.selectOne(Post.class, "select * from posts where id = ?", 99))
        .isInstanceOf(NotFoundException.class)
        .isInstanceOf(HttpException.class)
        .hasMessage("Not Found")
        .satisfies(e -> assertThat(((HttpException) e).status()).isEqualTo(404));
  }

  @Test
  void selectOneReturnsTheFirstRow() {
    insertPost("first", 1);
    insertPost("second", 2);

    assertThat(db.selectOne(Post.class, "select * from posts order by id").title()).isEqualTo("first");
  }

  @Test
  void execReportsRowsAffectedAndTheLastInsertId() {
    ExecResult first = db.exec("insert into posts (title, created_at) values (?, ?)", "a", "x");
    ExecResult second = db.exec("insert into posts (title, created_at) values (?, ?)", "b", "x");
    ExecResult updated = db.exec("update posts set votes = votes + 1");
    ExecResult deleted = db.exec("delete from posts where id = ?", first.lastInsertId());

    assertThat(first).isEqualTo(new ExecResult(1, 1));
    assertThat(second).isEqualTo(new ExecResult(1, 2));
    assertThat(updated).isEqualTo(new ExecResult(2, 0));
    assertThat(deleted.rowsAffected()).isEqualTo(1);
  }

  @Test
  void unpreparedRunsSeveralStatements() {
    db.unprepared("insert into posts (title, created_at) values ('a', 'x'); "
        + "insert into posts (title, created_at) values ('b', 'x');");

    assertThat(db.selectOne(Long.class, "select count(*) from posts")).isEqualTo(2L);
  }

  @Test
  void selectEachStreamsRowsWithoutCollecting() {
    insertPost("a", 1);
    insertPost("b", 2);
    List<String> seen = new ArrayList<>();

    db.selectEach(row -> seen.add(row.string("title") + row.intValue("votes")),
        "select title, votes from posts order by id");

    assertThat(seen).containsExactly("a1", "b2");
  }

  @Test
  void rowGettersReadByNameAndRejectNullsAndMissingColumns() {
    db.exec("insert into posts (title, votes, created_at, body) values (?, ?, ?, ?)",
        "a", 3, Instant.parse("2026-12-11T09:30:00Z"), null);

    Row row = db.selectOne(Row.class, "select * from posts");

    assertThat(row.longValue("id")).isEqualTo(1);
    assertThat(row.string("TITLE")).isEqualTo("a");
    assertThat(row.instant("created_at")).isEqualTo(Instant.parse("2026-12-11T09:30:00Z"));
    assertThat(row.isNull("body")).isTrue();
    assertThat(row.stringOrNull("body")).isNull();
    assertThat(row.has("nope")).isFalse();
    assertThat(row.bytes("title")).isEqualTo("a".getBytes(StandardCharsets.UTF_8));
    assertThat(row.toString()).isEqualTo("Row[id, title, votes, body, created_at]");
    assertThatThrownBy(() -> row.string("body"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'body'");
    assertThatThrownBy(() -> row.string("nope"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'nope'");
    assertThatThrownBy(() -> row.instant("title"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'title'")
        .hasMessageNotContaining("'a'");
  }
}
