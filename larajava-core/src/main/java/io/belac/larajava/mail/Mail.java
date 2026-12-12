package io.belac.larajava.mail;

import java.time.Duration;

/// Static facade forwarding to the active [MailManager], matching Laravel's `Mail::` facade.
public final class Mail {

  private Mail() {}

  public static MailManager manager() {
    return MailManager.KEY.get();
  }

  public static MailMessage message() {
    return MailMessage.create();
  }

  public static PendingMail mailer(String name) {
    return manager().pending().mailer(name);
  }

  public static PendingMail to(String... emails) {
    return manager().pending().to(emails);
  }

  public static PendingMail to(String email, String name) {
    return manager().pending().to(email, name);
  }

  public static PendingMail to(Address address) {
    return manager().pending().to(address);
  }

  public static PendingMail cc(String... emails) {
    return manager().pending().cc(emails);
  }

  public static PendingMail bcc(String... emails) {
    return manager().pending().bcc(emails);
  }

  public static SentMessage send(Mailable mailable) {
    return manager().pending().send(mailable);
  }

  public static SentMessage send(MailMessage message) {
    return manager().pending().send(message);
  }

  public static void queue(Mailable mailable) {
    manager().pending().queue(mailable);
  }

  public static void queue(MailMessage message) {
    manager().pending().queue(message);
  }

  public static void later(Duration delay, Mailable mailable) {
    manager().pending().later(delay, mailable);
  }

  public static void later(Duration delay, MailMessage message) {
    manager().pending().later(delay, message);
  }
}
