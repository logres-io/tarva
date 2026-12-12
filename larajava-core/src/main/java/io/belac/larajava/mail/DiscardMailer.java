package io.belac.larajava.mail;

import java.time.InstantSource;
import java.util.UUID;

/// No-op mailer that silently discards every email.
public final class DiscardMailer implements Mailer {

  private final InstantSource clock;

  public DiscardMailer(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public String mailerName() {
    return "discard";
  }

  @Override
  public SentMessage send(Email email) {
    return new SentMessage("discard-" + UUID.randomUUID(), email, mailerName(), clock.instant());
  }
}
