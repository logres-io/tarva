package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Config;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.config.Env;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabaseUrlTest {

  @Test
  void parsesPostgresWithCredentialsPortAndQuery() {
    DatabaseUrl url = DatabaseUrl.parse("postgres://app:s%40cret@db.local:5433/shop?sslmode=require");

    assertThat(url.dialect()).isEqualTo(Dialect.POSTGRES);
    assertThat(url.jdbcUrl()).isEqualTo("jdbc:postgresql://db.local:5433/shop?sslmode=require");
    assertThat(url.username()).isEqualTo("app");
    assertThat(url.password()).isEqualTo("s@cret");
  }

  @Test
  void parsesMysqlAndMariadbWithoutPortOrPassword() {
    DatabaseUrl mysql = DatabaseUrl.parse("mysql://root@localhost/app");
    DatabaseUrl maria = DatabaseUrl.parse("mariadb://u:p@10.0.0.2:3306/app");

    assertThat(mysql.dialect()).isEqualTo(Dialect.MYSQL);
    assertThat(mysql.jdbcUrl()).isEqualTo("jdbc:mysql://localhost/app");
    assertThat(mysql.username()).isEqualTo("root");
    assertThat(mysql.password()).isNull();
    assertThat(maria.dialect()).isEqualTo(Dialect.MARIADB);
    assertThat(maria.jdbcUrl()).isEqualTo("jdbc:mariadb://10.0.0.2:3306/app");
    assertThat(DatabaseUrl.parse("postgresql://h/db").dialect()).isEqualTo(Dialect.POSTGRES);
  }

  @Test
  void parsesRelativeAndAbsoluteSqliteFiles() {
    DatabaseUrl relative = DatabaseUrl.parse("sqlite:database/app.db");
    DatabaseUrl absolute = DatabaseUrl.parse("sqlite:///var/data/app.db");

    assertThat(relative.dialect()).isEqualTo(Dialect.SQLITE);
    assertThat(relative.jdbcUrl()).isEqualTo("jdbc:sqlite:database/app.db");
    assertThat(relative.username()).isNull();
    assertThat(absolute.jdbcUrl()).isEqualTo("jdbc:sqlite:/var/data/app.db");
  }

  @Test
  void refusesUnknownSchemesAndUnusableSqliteUrlsNamingTheVariable() {
    assertThatThrownBy(() -> DatabaseUrl.parse("oracle://x/y"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("DATABASE_URL")
        .hasMessageContaining("oracle");
    assertThatThrownBy(() -> DatabaseUrl.parse("app.db"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("DATABASE_URL");
    assertThatThrownBy(() -> DatabaseUrl.parse("sqlite::memory:"))
        .isInstanceOf(ConfigException.class);
    assertThatThrownBy(() -> DatabaseUrl.parse("sqlite:"))
        .isInstanceOf(ConfigException.class);
    assertThatThrownBy(() -> DatabaseUrl.parse("postgres:///db"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("host");
  }

  @Test
  void neverShowsThePassword() {
    DatabaseUrl url = DatabaseUrl.parse("postgres://app:topsecret@h/db");

    assertThat(url.toString()).doesNotContain("topsecret").contains("***");
    assertThatThrownBy(() -> DatabaseUrl.parse("postgres://app:top secret@h/db"))
        .isInstanceOf(ConfigException.class)
        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("top secret"));
  }

  @Test
  void readsSettingsWithDefaults() {
    DatabaseConfig defaults = DatabaseConfig.from(new Config(Env.of(Map.of("DATABASE_URL", "sqlite:a.db"))));
    DatabaseConfig custom = DatabaseConfig.from(new Config(Env.of(Map.of(
        "DATABASE_URL", "sqlite:a.db",
        "DB_MAX_CONNECTIONS", "4",
        "DB_MIN_IDLE", "1",
        "DB_CONNECTION_TIMEOUT", "2s",
        "DB_IDLE_TIMEOUT", "5m",
        "DB_STATEMENT_CACHE_SIZE", "64"))));

    assertThat(defaults.maxConnections()).isEqualTo(10);
    assertThat(defaults.minIdle()).isZero();
    assertThat(defaults.connectionTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(defaults.idleTimeout()).isEqualTo(Duration.ofSeconds(60));
    assertThat(defaults.statementCacheSize()).isEqualTo(256);
    assertThat(custom.maxConnections()).isEqualTo(4);
    assertThat(custom.minIdle()).isEqualTo(1);
    assertThat(custom.connectionTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(custom.idleTimeout()).isEqualTo(Duration.ofMinutes(5));
    assertThat(custom.statementCacheSize()).isEqualTo(64);
    assertThatThrownBy(() -> DatabaseConfig.from(new Config(Env.of(Map.of()))))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("DATABASE_URL");
  }
}
