package dev.seroni.notification;

import dev.seroni.mail.Mail;
import dev.seroni.mail.MailMessage;

/// Delivers [Notification#toMail(Notifiable)] via Seroni's [Mail] facade.
public final class MailNotificationChannel implements NotificationChannel {

  public static final MailNotificationChannel INSTANCE = new MailNotificationChannel();

  private MailNotificationChannel() {}

  @Override
  public String channelName() {
    return "mail";
  }

  @Override
  public void send(Notifiable recipient, Notification notification) {
    MailMessage message = notification.toMail(recipient);
    if (message == null) {
      return;
    }
    String address = recipient.routeNotificationFor("mail");
    if (address == null || address.isBlank()) {
      Mail.send(message);
    } else {
      Mail.to(address).send(message);
    }
  }
}
