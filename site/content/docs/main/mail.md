---
title: Mail & Notifications
lead: Send transactional emails via pure-Java SMTP or pluggable mailers, route multi-channel notifications, and assert with MailFake.
---

## Sending Mail & Notifications

:::tabs
```java Java 27
Mail.to("ada@seroni.dev")
    .subject("Invoice #1042 Paid")
    .html(views.renderHtml("mail/invoice", Map.of("id", 1042)))
    .send();

// Multi-channel notifications (mail, database, SMS):
Notify.send(user, new InvoicePaidNotification(invoice));
```
```ts TypeScript
await mailer.send({
  to: ["ada@seroni.dev"],
  subject: "Invoice #1042 Paid",
  html: "<p>Thank you for your payment.</p>",
});
```
:::

## Testing with `MailFake`

Swap the mailer for `MailFake` in tests and verify recipients, subjects, and content without touching an SMTP server:

```ts
const mail = new MailFake();
await mail.send({ to: ["ada@seroni.dev"], subject: "Welcome", text: "Hi Ada" });
mail.assertSent((m) => m.subject === "Welcome");
```
