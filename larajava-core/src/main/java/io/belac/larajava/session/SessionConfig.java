package io.belac.larajava.session;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.foundation.Lottery;
import io.belac.larajava.http.SameSite;
import java.time.Duration;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Session settings from `SESSION_*` environment variables.
@ValueBased
public record SessionConfig(
    String driver,
    Duration lifetime,
    boolean encrypt,
    String cookieName,
    String path,
    @Nullable String domain,
    @Nullable Boolean secureCookie,
    SameSite sameSite,
    boolean expireOnClose,
    String table,
    String filesDirectory,
    Lottery lottery,
    boolean appUrlHttps) {

  public SessionConfig {
    if (driver.isBlank()) {
      throw new ConfigException("SESSION_DRIVER must not be blank");
    }
    if (lifetime.isNegative() || lifetime.isZero()) {
      throw new ConfigException("SESSION_LIFETIME must be positive");
    }
    if (cookieName.isBlank()) {
      throw new ConfigException("SESSION_COOKIE must not be blank");
    }
  }

  public static SessionConfig from(Config config) {
    String driver = config.string("session.driver", "cookie").toLowerCase(Locale.ROOT);
    Duration lifetime = parseLifetime(config);
    boolean encrypt = config.bool("session.encrypt", false);
    String defaultCookie = slug(config.appName()) + "_session";
    String cookieName = config.string("session.cookie", defaultCookie);
    String path = config.string("session.path", "/");
    String domain = config.raw("session.domain");
    Boolean secure = config.raw("session.secure-cookie") == null
        ? null
        : config.bool("session.secure-cookie", false);
    SameSite sameSite = SameSite.parse(config.string("session.same-site", "lax"));
    boolean expireOnClose = config.bool("session.expire-on-close", false);
    String table = config.string("session.table", "sessions");
    String files = config.string("session.files", "storage/framework/sessions");
    String appUrl = config.raw("app.url");
    boolean https = appUrl != null && appUrl.toLowerCase(Locale.ROOT).startsWith("https://");
    return new SessionConfig(
        driver,
        lifetime,
        encrypt,
        cookieName,
        path,
        domain,
        secure,
        sameSite,
        expireOnClose,
        table,
        files,
        Lottery.odds(2, 100),
        https);
  }

  /// A copy with different garbage-collection lottery odds.
  public SessionConfig withLottery(Lottery newLottery) {
    return new SessionConfig(
        driver, lifetime, encrypt, cookieName, path, domain, secureCookie, sameSite,
        expireOnClose, table, filesDirectory, newLottery, appUrlHttps);
  }

  private static Duration parseLifetime(Config config) {
    String raw = config.raw("session.lifetime");
    if (raw == null) {
      return Duration.ofMinutes(120);
    }
    boolean allDigits = true;
    for (int i = 0; i < raw.length(); i++) {
      if (!Character.isDigit(raw.charAt(i))) {
        allDigits = false;
        break;
      }
    }
    if (allDigits) {
      long minutes = Long.parseLong(raw);
      return Duration.ofMinutes(minutes);
    }
    return config.duration("session.lifetime", Duration.ofMinutes(120));
  }

  private static String slug(String appName) {
    StringBuilder sb = new StringBuilder(appName.length());
    boolean lastUnderscore = false;
    for (int i = 0; i < appName.length(); i++) {
      char c = Character.toLowerCase(appName.charAt(i));
      if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
        sb.append(c);
        lastUnderscore = false;
      } else if (!lastUnderscore && !sb.isEmpty()) {
        sb.append('_');
        lastUnderscore = true;
      }
    }
    while (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '_') {
      sb.setLength(sb.length() - 1);
    }
    return sb.isEmpty() ? "larajava" : sb.toString();
  }
}
