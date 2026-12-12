package io.belac.larajava.mail;

import java.time.InstantSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/// In-memory mailer storing every [SentMessage] for local inspection and testing.
public final class ArrayMailer implements Mailer {

  private final InstantSource clock;
  private final CopyOnWriteArrayList<SentMessage> sent = new CopyOnWriteArrayList<>();

  public ArrayMailer(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public String mailerName() {
    return "array";
  }

  @Override
  public SentMessage send(Email email) {
    SentMessage message = new SentMessage("array-" + UUID.randomUUID(), email, mailerName(), clock.instant());
    sent.add(message);
    return message;
  }

  public List<SentMessage> sent() {
    return List.copyOf(sent);
  }

  public void clear() {
    sent.clear();
  }
}
