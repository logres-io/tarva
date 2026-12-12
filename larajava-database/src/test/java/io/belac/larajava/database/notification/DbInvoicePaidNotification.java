package io.belac.larajava.database.notification;

import io.belac.larajava.ValueBased;
import io.belac.larajava.notification.AfterCommitNotification;
import io.belac.larajava.notification.Notifiable;
import io.belac.larajava.notification.Notification;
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
