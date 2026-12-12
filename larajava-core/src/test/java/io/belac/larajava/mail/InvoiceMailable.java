package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;

@ValueBased
record InvoiceMailable(long invoiceId, String pdfText) implements Mailable {

  @Override
  public MailMessage build() {
    return MailMessage.create()
        .subject("Invoice #" + invoiceId)
        .text("Attached is invoice #" + invoiceId)
        .attach(
            "invoice-" + invoiceId + ".pdf",
            pdfText.getBytes(StandardCharsets.UTF_8),
            "application/pdf")
        .header("X-Invoice-Id", Long.toString(invoiceId));
  }
}
