package dev.tarva.database.notification;

import dev.tarva.ValueBased;
import dev.tarva.notification.AfterCommitNotification;
import dev.tarva.notification.Notifiable;
import dev.tarva.notification.Notification;
import java.util.List;
import java.util.Map;

@ValueBased
record DbInvoicePaidNotification(long invoiceId, int cents)
    implements Notification, AfterCommitNotification {

  @Override
  public List<String> via(Notifiable recipient) {
    return List.of("database");
  }

  @Override
  public Map<String, Object> toDatabase(Notifiable recipient) {
    return Map.of("invoice_id", invoiceId, "cents", cents);
  }
}
