package dev.seroni.mail;

/// Transport backend delivering rendered [Email] messages (for example `log`, `array`, `discard`,
/// `resend`, `ses`, `failover`).
public interface Mailer {

  String mailerName();

  SentMessage send(Email email);
}
