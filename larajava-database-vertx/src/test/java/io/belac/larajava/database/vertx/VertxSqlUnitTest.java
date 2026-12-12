package io.belac.larajava.database.vertx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.ConfigException;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.Dialect;
import io.vertx.core.buffer.Buffer;
import io.vertx.mysqlclient.MySQLException;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgException;
import io.vertx.pgclient.SslMode;
import io.vertx.sqlclient.ClosedConnectionException;
import io.vertx.sqlclient.Tuple;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class VertxSqlUnitTest {

  @Test
  void placeholderRewriterConvertsOnlyUnquotedPlaceholders() {
    assertThat(PlaceholderRewriter.toPostgres("select * from users where id = ? and name = ?"))
        .isEqualTo("select * from users where id = $1 and name = $2");

    assertThat(PlaceholderRewriter.toPostgres(
        "select 'what?' as q, 'it''s ?' as q2, \"col?\" from t where a = ? -- ignore ?\n"
            + "/* block ? */ and b = $$dollar ?$$ and c = $tag$? tagged$tag$ and d = ?"))
        .isEqualTo(
            "select 'what?' as q, 'it''s ?' as q2, \"col?\" from t where a = $1 -- ignore ?\n"
                + "/* block ? */ and b = $$dollar ?$$ and c = $tag$? tagged$tag$ and d = $2");

    String noParams = "select 1";
    assertThat(PlaceholderRewriter.toPostgres(noParams)).isSameAs(noParams);
  }

  @Test
  void connectOptionsParsePostgresAndMysqlAndRejectSqlite() {
    DatabaseConfig pgCfg = DatabaseConfig.of(
        "postgres://alice:s3cret@db.internal:5433/larajava?sslmode=require");
    PgConnectOptions pg = VertxConnectOptions.postgres(pgCfg);
    assertThat(pg.getHost()).isEqualTo("db.internal");
    assertThat(pg.getPort()).isEqualTo(5433);
    assertThat(pg.getDatabase()).isEqualTo("larajava");
    assertThat(pg.getUser()).isEqualTo("alice");
    assertThat(pg.getPassword()).isEqualTo("s3cret");
    assertThat(pg.getSslMode()).isEqualTo(SslMode.REQUIRE);
    assertThat(pg.getCachePreparedStatements()).isTrue();
    assertThat(pg.getPipeliningLimit()).isEqualTo(VertxConnectOptions.DEFAULT_PG_PIPELINING_LIMIT);

    DatabaseConfig myCfg = DatabaseConfig.of("mysql://bob:pw@127.0.0.1/shop");
    var my = VertxConnectOptions.mysql(myCfg);
    assertThat(my.getHost()).isEqualTo("127.0.0.1");
    assertThat(my.getPort()).isEqualTo(3306);
    assertThat(my.getDatabase()).isEqualTo("shop");
    assertThat(my.getUser()).isEqualTo("bob");

    assertThatThrownBy(() -> VertxConnectOptions.requireSupportedDialect(Dialect.SQLITE))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("SQLite");
  }

  @Test
  void tuplesBindAllSupportedTypesAndRejectUnknownTypes() {
    UUID id = UUID.fromString("01900000-0000-7000-8000-000000000001");
    Instant now = Instant.parse("2026-12-12T10:15:30.123456789Z");
    byte[] raw = "hi".getBytes(StandardCharsets.UTF_8);

    Tuple t = VertxTuples.bind(
        new Object[] {
          "hello",
          42,
          99L,
          new BigDecimal("12.34"),
          BigInteger.valueOf(7),
          true,
          now,
          LocalDate.of(2026, 12, 12),
          LocalDateTime.of(2026, 12, 12, 10, 15),
          LocalTime.of(10, 15),
          id,
          raw,
          PgStatus.PUBLISHED,
          null
        },
        Dialect.POSTGRES);

    assertThat(t.size()).isEqualTo(14);
    assertThat(t.getString(0)).isEqualTo("hello");
    assertThat(t.getInteger(1)).isEqualTo(42);
    assertThat(t.getLong(2)).isEqualTo(99L);
    assertThat(t.getBigDecimal(3)).isEqualByComparingTo("12.34");
    assertThat(t.getBigDecimal(4)).isEqualByComparingTo("7");
    assertThat(t.getBoolean(5)).isTrue();
    assertThat(t.getLocalDateTime(6)).isEqualTo(LocalDateTime.of(2026, 12, 12, 10, 15, 30, 123_456_000));
    assertThat(t.getLocalDate(7)).isEqualTo(LocalDate.of(2026, 12, 12));
    assertThat(t.getUUID(10)).isEqualTo(id);
    assertThat(t.getBuffer(11)).isEqualTo(Buffer.buffer(raw));
    assertThat(t.getString(12)).isEqualTo("PUBLISHED");
    assertThat(t.getValue(13)).isNull();

    assertThatThrownBy(() -> VertxTuples.bind(new Object[] {new Object()}, Dialect.POSTGRES))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("cannot bind");
  }

  @Test
  void exceptionsClassifyPostgresMysqlAndConnectionErrors() {
    assertThat(VertxExceptions.classify(new PgException("dup", "ERROR", "23505", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
    assertThat(VertxExceptions.classify(new PgException("fk", "ERROR", "23503", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);
    assertThat(VertxExceptions.classify(new PgException("chk", "ERROR", "23514", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.CHECK_VIOLATION);
    assertThat(VertxExceptions.classify(new PgException("dl", "ERROR", "40P01", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.DEADLOCK);
    assertThat(VertxExceptions.classify(new PgException("lt", "ERROR", "55P03", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.LOCK_TIMEOUT);
    assertThat(VertxExceptions.classify(new PgException("conn", "FATAL", "08006", ""), Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.CONNECTION_FAILURE);

    assertThat(VertxExceptions.classify(new MySQLException("dup", 1062, "23000"), Dialect.MYSQL))
        .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
    assertThat(VertxExceptions.classify(new MySQLException("dl", 1213, "40001"), Dialect.MYSQL))
        .isEqualTo(DatabaseFailure.DEADLOCK);
    assertThat(VertxExceptions.classify(ClosedConnectionException.INSTANCE, Dialect.POSTGRES))
        .isEqualTo(DatabaseFailure.CONNECTION_FAILURE);
  }
}
