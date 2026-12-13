package dev.seroni.database.notification;

import dev.seroni.ValueBased;
import dev.seroni.notification.AfterCommitNotification;
import dev.seroni.notification.Notifiable;
import dev.seroni.notification.Notification;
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
