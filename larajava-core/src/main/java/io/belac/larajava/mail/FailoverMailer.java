package io.belac.larajava.mail;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Tries configured [Mailer] transports in order, logging a warning on failure and falling back to
/// the next mailer.
public final class FailoverMailer implements Mailer {

  private static final Logger LOG = LoggerFactory.getLogger(FailoverMailer.class);

  private final List<Mailer> chain;

  public FailoverMailer(List<Mailer> chain) {
    if (chain.isEmpty()) {
      throw new IllegalArgumentException("failover mailer requires at least one transport");
    }
    this.chain = List.copyOf(chain);
  }

  @Override
  public String mailerName() {
    return "failover";
  }

  @Override
  public SentMessage send(Email email) {
    RuntimeException lastError = null;
    for (Mailer mailer : chain) {
      try {
        return mailer.send(email);
      } catch (RuntimeException e) {
        lastError = e;
        LOG.atWarn()
            .setMessage("mailer failed, trying next failover transport")
            .addKeyValue("mailer", mailer.mailerName())
            .setCause(e)
            .log();
      }
    }
    throw new MailException("all failover mailers failed", lastError);
  }
}
