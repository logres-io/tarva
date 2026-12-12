package io.belac.larajava.mail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Fluent mail dispatcher created via `Mail.to(...)`, `Mail.cc(...)`, `Mail.bcc(...)`, or
/// `Mail.mailer(...)`.
public final class PendingMail {

  private final MailManager manager;
  private @Nullable String mailerName;
  private @Nullable String queueName;
  private @Nullable String queueConnection;
  private final List<Address> to = new ArrayList<>();
  private final List<Address> cc = new ArrayList<>();
  private final List<Address> bcc = new ArrayList<>();
  private final List<Address> replyTo = new ArrayList<>();

  PendingMail(MailManager manager) {
    this.manager = manager;
  }

  public PendingMail mailer(String mailerName) {
    this.mailerName = mailerName;
    return this;
  }

  public PendingMail to(String... emails) {
    for (String e : emails) {
      to.add(Address.of(e));
    }
    return this;
  }

  public PendingMail to(String email, String name) {
    to.add(Address.of(email, name));
    return this;
  }

  public PendingMail to(Address address) {
    to.add(address);
    return this;
  }

  public PendingMail cc(String... emails) {
    for (String e : emails) {
      cc.add(Address.of(e));
    }
    return this;
  }

  public PendingMail cc(Address address) {
    cc.add(address);
    return this;
  }

  public PendingMail bcc(String... emails) {
    for (String e : emails) {
      bcc.add(Address.of(e));
    }
    return this;
  }

  public PendingMail bcc(Address address) {
    bcc.add(address);
    return this;
  }

  public PendingMail replyTo(String email) {
    replyTo.add(Address.of(email));
    return this;
  }

  public PendingMail onQueue(String queue) {
    this.queueName = queue;
    return this;
  }

  public PendingMail onConnection(String connection) {
    this.queueConnection = connection;
    return this;
  }

  public SentMessage send(Mailable mailable) {
    Email email = buildEmail(mailable.build());
    return manager.deliver(email, mailable, mailerName);
  }

  public SentMessage send(MailMessage message) {
    Email email = buildEmail(message);
    return manager.deliver(email, null, mailerName);
  }

  public void queue(Mailable mailable) {
    later(Duration.ZERO, mailable);
  }

  public void queue(MailMessage message) {
    later(Duration.ZERO, message);
  }

  public void later(Duration delay, Mailable mailable) {
    Email email = buildEmail(mailable.build());
    manager.enqueue(email, mailable, mailerName, queueName, queueConnection, delay);
  }

  public void later(Duration delay, MailMessage message) {
    Email email = buildEmail(message);
    manager.enqueue(email, null, mailerName, queueName, queueConnection, delay);
  }

  private Email buildEmail(MailMessage message) {
    return message.build(manager.defaultFrom(), to, cc, bcc, replyTo);
  }
}
