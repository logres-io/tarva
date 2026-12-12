package io.belac.larajava.mail;

import java.time.InstantSource;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Development mailer that logs structured metadata (never email bodies or secrets) via SLF4J.
public final class LogMailer implements Mailer {

  private static final Logger LOG = LoggerFactory.getLogger(LogMailer.class);

  private final InstantSource clock;

  public LogMailer(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public String mailerName() {
    return "log";
  }

  @Override
  public SentMessage send(Email email) {
    String id = "log-" + UUID.randomUUID();
    LOG.atInfo()
        .setMessage("mail sent via log transport")
        .addKeyValue("mailer", mailerName())
        .addKeyValue("message_id", id)
        .addKeyValue("from", email.from().email())
        .addKeyValue("to_count", email.to().size())
        .addKeyValue("subject", email.subject())
        .addKeyValue("attachments", email.attachments().size())
        .log();
    return new SentMessage(id, email, mailerName(), clock.instant());
  }
}
