package dev.seroni.mail;

import dev.seroni.ValueBased;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Configuration for [SmtpMailer] (`MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`,
/// `MAIL_ENCRYPTION`).
@ValueBased
public record SmtpConfig(
    String host,
    int port,
    @Nullable String username,
    @Nullable String password,
    String encryption,
    Duration timeout,
    String ehloDomain) {

  public static SmtpConfig of(String host, int port) {
    return new SmtpConfig(host, port, null, null, "none", Duration.ofSeconds(15), "localhost");
  }
}
