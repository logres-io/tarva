package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ModelMappingTest {

  private static final Instant AT = Instant.parse("2026-12-11T09:30:00Z");
  private static final Instant LATER = Instant.parse("2026-12-12T10:00:00Z");

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
    db = test.db();
    db.unprepared("""
        create table posts (
          id integer primary key, user_id integer not null, title text not null, body text,
          status text not null, votes integer not null default 0, rating real,
          published_at text, created_at text not null, updated_at text not null
        );
        create table personal_access_tokens (
          id text primary key, user_id integer not null, name text not null, secret blob not null,
          scope text, uses integer not null, weight real not null, rate_limit integer,
          last_ip integer, revoked integer, expires_at text, replaced_by text, fingerprint blob
        )""");
    db.exec("""
        insert into posts (id, user_id, title, body, status, votes, rating, published_at,
          created_at, updated_at)
        values (1, 7, 'Hello', 'Text', 'PUBLISHED', 3, 4.5, ?, ?, ?),
               (2, 7, 'Draft', null, 'DRAFT', 0, null, null, ?, ?)""",
        LATER, AT, LATER, AT, AT);
  }

  @AfterEach
  void close() {
    test.close();
  }

  private Post post(long id) {
    return db.selectOne(Post_.META::map, "select * from posts where id = ?", id);
  }

  @Test
  void mapReadsEveryColumnAndLeavesRelationshipsAndCountsNull() {
    assertThat(post(1)).isEqualTo(new Post(
        1, 7, "Hello", "Text", PostStatus.PUBLISHED, 3, 4.5, LATER, AT, LATER,
        null, null, null, null));
  }

  @Test
  void mapReadsNullColumnsIntoNullableComponents() {
    assertThat(post(2)).isEqualTo(new Post(
        2, 7, "Draft", null, PostStatus.DRAFT, 0, null, null, AT, AT, null, null, null, null));
  }

  @Test
  void mapReadsEverySupportedType() {
    UUID id = UUID.fromString("01937a1e-7c00-7000-8000-000000000001");
    UUID next = UUID.fromString("01937a1e-7c00-7000-8000-000000000002");
    LocalDateTime expires = LocalDateTime.parse("2027-01-01T00:00:00");
    db.exec("insert into personal_access_tokens values (?, 7, 'ci', ?, 'WRITE', 2, 0.5, 60, "
        + "167772161, 1, ?, ?, ?)", id, new byte[] {1, 2}, expires, next, new byte[] {9});
    db.exec("insert into personal_access_tokens (id, user_id, name, secret, uses, weight) "
        + "values (?, 7, 'bare', ?, 0, 1.0)", next, new byte[] {3});

    List<ApiToken> tokens = db.select(ApiToken_.META::map,
        "select * from personal_access_tokens order by name");

    ApiToken bare = tokens.get(0);
    assertThat(bare.id()).isEqualTo(next);
    assertThat(bare.secret()).containsExactly(3);
    assertThat(bare.scope()).isNull();
    assertThat(bare.rateLimit()).isNull();
    assertThat(bare.lastIp()).isNull();
    assertThat(bare.revoked()).isNull();
    assertThat(bare.expiresAt()).isNull();
    assertThat(bare.replacedBy()).isNull();
    assertThat(bare.fingerprint()).isNull();
    ApiToken ci = tokens.get(1);
    assertThat(ci.id()).isEqualTo(id);
    assertThat(ci.userId()).isEqualTo(7);
    assertThat(ci.secret()).containsExactly(1, 2);
    assertThat(ci.scope()).isEqualTo(TokenScope.WRITE);
    assertThat(ci.uses()).isEqualTo(2);
    assertThat(ci.weight()).isEqualTo(0.5);
    assertThat(ci.rateLimit()).isEqualTo(60);
    assertThat(ci.lastIp()).isEqualTo(167772161L);
    assertThat(ci.revoked()).isTrue();
    assertThat(ci.expiresAt()).isEqualTo(expires);
    assertThat(ci.replacedBy()).isEqualTo(next);
    assertThat(ci.fingerprint()).containsExactly(9);
    assertThat(ApiToken_.META.key(ci)).isEqualTo(id);
  }

  @Test
  void mapRefusesNullInANonNullColumn() {
    assertThatThrownBy(() -> db.select(Post_.META::map, "select null as status, * from posts"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'status'");
  }

  @Test
  void aBoundMapperReadsColumnsByPositionInAnyOrder() {
    List<Post> posts = db.select(Post_.META, "select 'x' as extra, updated_at, created_at, "
        + "published_at, rating, votes, status, body, title, user_id, id from posts order by id");
    assertThat(posts).containsExactly(post(1), post(2));
  }

  @Test
  void aBoundMapperNamesAMissingColumn() {
    assertThatThrownBy(() -> db.select(Post_.META, "select id, title from posts"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Post needs column 'user_id', which the result does not have");
  }

  @Test
  void fromValuesBuildsAModelThroughTheConstructor() {
    Post built = Post_.META.fromValues(Values.of(
        Post_.TITLE, "Hi", Post_.USER_ID, 7, Post_.STATUS, "DRAFT", Post_.VOTES, 2,
        Post_.CREATED_AT, AT, Post_.UPDATED_AT, LATER, "ignored", 1));
    assertThat(built).isEqualTo(new Post(
        0, 7, "Hi", null, PostStatus.DRAFT, 2, null, null, AT, LATER, null, null, null, null));
    assertThat(Post_.META.fromValues(Post_.META.values(post(1)))).isEqualTo(post(1));
    assertThat(User_.META.fromValues(Values.of(User_.ID, 3, User_.NAME, "Ada", User_.EMAIL, "a@x",
        User_.ADMIN, false, User_.CREDIT, 5, User_.CREATED_AT, AT, User_.UPDATED_AT, AT)).credit())
        .isEqualByComparingTo("5");
    assertThatThrownBy(() -> Post_.META.fromValues(Values.of(Post_.USER_ID, 7)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("'title' cannot be null");
  }

  @Test
  void getReadsAnyComponent() {
    Post post = post(1);
    User author = new User(7, "Ada", "ada@example.com", false, java.math.BigDecimal.ONE, AT, AT,
        null, null, null, null);
    assertThat(Post_.META.get(post, Post_.TITLE)).isEqualTo("Hello");
    assertThat(Post_.META.get(post, Post_.VOTES)).isEqualTo(3L);
    assertThat(Post_.META.get(post, "user")).isNull();
    assertThat(Post_.META.get(Post_.META.with(post, "user", author), "user")).isEqualTo(author);
    assertThat(Post_.META.get(Post_.META.with(post, "commentsCount", 2), "commentsCount"))
        .isEqualTo(2);
    assertThatThrownBy(() -> Post_.META.get(post, "nope"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Post has no column, relationship or count 'nope'");
  }

  @Test
  void valuesListEveryColumnInOrderAndInsertTheSameRow() {
    Post post = post(1);
    Values values = Post_.META.values(post);

    assertThat(values.columns()).isEqualTo(Post_.META.columns());
    assertThat(values.get(Post_.TITLE)).isEqualTo("Hello");
    assertThat(values.get(Post_.STATUS)).isEqualTo(PostStatus.PUBLISHED);

    db.table("posts").insert(values.with(Post_.ID, 3L));
    assertThat(post(3)).isEqualTo(Post_.META.with(post, Post_.ID, 3L));
  }

  @Test
  void valueReadsOneColumn() {
    Post post = post(1);
    assertThat(Post_.META.value(post, Post_.USER_ID)).isEqualTo(7L);
    assertThat(Post_.META.value(post, "published_at")).isEqualTo(LATER);
    assertThat(Post_.META.key(post)).isEqualTo(1L);
    assertThatThrownBy(() -> Post_.META.value(post, "user"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Post has no column 'user'");
  }

  @Test
  void withReplacesAColumnConvertingNumbers() {
    Post post = post(1);
    Post voted = Post_.META.with(post, Post_.VOTES, 10);
    assertThat(voted.votes()).isEqualTo(10);
    assertThat(voted).isEqualTo(new Post(
        1, 7, "Hello", "Text", PostStatus.PUBLISHED, 10, 4.5, LATER, AT, LATER,
        null, null, null, null));
    assertThat(Post_.META.with(post, Post_.BODY, null).body()).isNull();
    assertThat(Post_.META.with(post, Post_.STATUS, "ARCHIVED").status())
        .isEqualTo(PostStatus.ARCHIVED);
    assertThat(Post_.META.with(post, Post_.RATING, 2).rating()).isEqualTo(2.0);
  }

  @Test
  void withReplacesARelationshipAndACount() {
    Post post = post(1);
    User author = new User(7, "Ada", "ada@example.com", false, java.math.BigDecimal.ONE, AT, AT,
        null, null, null, null);
    Comment comment = new Comment(1, 1, 7, "Nice", AT, null, null);

    Post loaded = Post_.META.with(Post_.META.with(post, "user", author), "comments",
        List.of(comment));
    Post counted = Post_.META.with(loaded, "commentsCount", 1L);

    assertThat(counted.user()).isEqualTo(author);
    assertThat(counted.comments()).containsExactly(comment);
    assertThat(counted.commentsCount()).isEqualTo(1);
    assertThat(counted.title()).isEqualTo("Hello");
    assertThat(Post_.META.with(counted, "user", null).user()).isNull();
  }

  @Test
  void withRefusesUnknownNamesNullsAndWrongTypes() {
    Post post = post(1);
    assertThatThrownBy(() -> Post_.META.with(post, "userId", 1L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Post has no column, relationship or count 'userId'");
    assertThatThrownBy(() -> Post_.META.with(post, Post_.TITLE, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("'title' cannot be null");
    assertThatThrownBy(() -> Post_.META.with(post, Post_.VOTES, "ten"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("'votes' takes a long, not a String");
    assertThatThrownBy(() -> Post_.META.with(post, "user", "Ada"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("'user' takes a User, not a String");
    assertThatThrownBy(() -> Post_.META.with(post, "comments", "x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Post_.META.with(post, Post_.STATUS, "GONE"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
