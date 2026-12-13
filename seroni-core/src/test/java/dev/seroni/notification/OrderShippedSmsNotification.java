package dev.seroni.notification;

import java.util.List;

final class OrderShippedSmsNotification implements Notification {

  private final String orderId;

  OrderShippedSmsNotification(String orderId) {
    this.orderId = orderId;
  }

  @Override
  public List<String> via(Notifiable recipient) {
    return List.of("sms");
  }

  @Override
  public SmsMessage toSms(Notifiable recipient) {
    return SmsMessage.of("Order " + orderId + " has shipped!");
  }
}
