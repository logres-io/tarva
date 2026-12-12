package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.ConfigException;
import java.net.URI;
import java.net.URISyntaxException;
import org.jspecify.annotations.Nullable;

/// `DATABASE_URL`, parsed into a dialect, a JDBC URL and credentials.
///
/// | URL | JDBC URL |
/// |---|---|
/// | `postgres://user:pass@host:5432/app` (or `postgresql://`) | `jdbc:postgresql://host:5432/app` |
/// | `mysql://user:pass@host:3306/app` | `jdbc:mysql://host:3306/app` |
/// | `mariadb://user:pass@host:3306/app` | `jdbc:mariadb://host:3306/app` |
/// | `sqlite:database/app.db` | `jdbc:sqlite:database/app.db` (relative to the working directory) |
/// | `sqlite:///var/data/app.db` | `jdbc:sqlite:/var/data/app.db` |
///
/// A query string is passed to the driver as is. User and password may be percent-encoded.
/// [#toString()] never shows the password, and errors never quote the URL.
@ValueBased
public record DatabaseUrl(
    Dialect dialect, String jdbcUrl, @Nullable String username, @Nullable String password) {

  private static final String VARIABLE = "DATABASE_URL";

  /// Parses a URL; throws [ConfigException] naming `DATABASE_URL` when it cannot.
  public static DatabaseUrl parse(String url) {
    int colon = url.indexOf(':');
    String scheme = colon < 0 ? "" : url.substring(0, colon);
    return switch (scheme) {
      case "sqlite" -> sqlite(url.substring(colon + 1));
      case "postgres", "postgresql" -> server(url, Dialect.POSTGRES, "jdbc:postgresql://");
      case "mysql" -> server(url, Dialect.MYSQL, "jdbc:mysql://");
      case "mariadb" -> server(url, Dialect.MARIADB, "jdbc:mariadb://");
      default -> throw new ConfigException(
          VARIABLE + " has an unknown scheme '" + scheme
              + "': use postgres://, mysql://, mariadb:// or sqlite:");
    };
  }

  private static DatabaseUrl sqlite(String rest) {
    String path;
    if (rest.startsWith("///")) {
      path = rest.substring(2);
    } else if (rest.startsWith("//")) {
      throw new ConfigException(
          VARIABLE + " names a SQLite file as sqlite:relative/path.db or sqlite:///absolute/path.db");
    } else {
      path = rest;
    }
    int query = path.indexOf('?');
    String file = query < 0 ? path : path.substring(0, query);
    if (file.isEmpty()) {
      throw new ConfigException(VARIABLE + " must name a SQLite file, as in sqlite:database/app.db");
    }
    if (file.equals(":memory:") || file.startsWith("file:")) {
      throw new ConfigException(
          VARIABLE + " must name a SQLite file: in-memory databases are not supported, "
              + "since each pooled connection would see its own");
    }
    return new DatabaseUrl(Dialect.SQLITE, "jdbc:sqlite:" + path, null, null);
  }

  private static DatabaseUrl server(String url, Dialect dialect, String jdbcPrefix) {
    URI uri;
    try {
      uri = new URI(url);
    } catch (URISyntaxException e) {
      throw new ConfigException(
          VARIABLE + " is not a valid URL; percent-encode special characters in the password");
    }
    String host = uri.getHost();
    if (host == null || host.isEmpty()) {
      throw new ConfigException(VARIABLE + " must name a host, as in postgres://user:pass@host/db");
    }
    StringBuilder jdbc = new StringBuilder(64).append(jdbcPrefix).append(host);
    if (uri.getPort() >= 0) {
      jdbc.append(':').append(uri.getPort());
    }
    String path = uri.getRawPath();
    jdbc.append(path == null || path.isEmpty() ? "/" : path);
    if (uri.getRawQuery() != null) {
      jdbc.append('?').append(uri.getRawQuery());
    }
    String user = null;
    String pass = null;
    String info = uri.getUserInfo();
    if (info != null) {
      int split = info.indexOf(':');
      user = split < 0 ? info : info.substring(0, split);
      pass = split < 0 ? null : info.substring(split + 1);
    }
    return new DatabaseUrl(dialect, jdbc.toString(), user, pass);
  }

  @Override
  public String toString() {
    return "DatabaseUrl[dialect=" + dialect + ", jdbcUrl=" + jdbcUrl + ", username=" + username
        + ", password=" + (password == null ? "none" : "***") + "]";
  }
}
