---
title: Mail & Notifications
lead: Send transactional emails via zero-dependency SMTP, Resend, SES, or failover mailers, route multi-channel notifications, and assert delivery with MailFake and NotificationFake.
---

## Sending Mail

Both Tarva Java and `@tarvajs/async` provide zero-dependency mailers (`SmtpMailer` with STARTTLS & implicit TLS, `ResendMailer`, `SesMailer` signed with built-in AWS SigV4, `FailoverMailer`, `LogMailer`, `ArrayMailer`, and `DiscardMailer`) plus fluent `Mailable` and `PendingMail` builders.

:::tabs
```java Java 27
Mail.to("ada@tarva.dev").send(
    Mail.message()
        .subject("Invoice #1042 Paid")
        .view("mail/invoice", Map.of("id", 1042)));

// Or send a reusable Mailable / queue asynchronously:
Mail.to("ada@tarva.dev").queue(new InvoicePaidMail(invoice));
```
```ts TypeScript
import { FailoverMailer, Mailable, PendingMail, ResendMailer, SesMailer, SmtpMailer } from "@tarvajs/async";

const mailer = new FailoverMailer([
  new ResendMailer({ apiKey: process.env.RESEND_API_KEY!, defaultFrom: "billing@tarva.dev" }),
  new SmtpMailer({ host: "smtp.example.com", port: 587, starttls: true, username, password }),
  new SesMailer({
    region: "us-east-1",
    credentials: { accessKeyId, secretAccessKey },
    defaultFrom: "billing@tarva.dev",
  }),
]);

class InvoicePaidMail extends Mailable {
  constructor(private readonly invoiceId: number) {
    super();
  }
  build(): this {
    return this.subject(`Invoice #${this.invoiceId} Paid`).html("<p>Thank you for your payment.</p>");
  }
}

await new PendingMail(mailer).to("ada@tarva.dev").send(new InvoicePaidMail(1042));
```
:::

## Multi-Channel Notifications

Route notifications across mail, database, Slack, and SMS channels from a single notification object:

:::tabs
```java Java 27
Notify.send(user, new InvoicePaidNotification(invoice));

// Defer delivery until the enclosing DB.transaction(...) commits:
Notify.sendAfterCommit(user, new InvoicePaidNotification(invoice));
```
```ts TypeScript
import {
  DatabaseNotificationChannel,
  MailNotificationChannel,
  MemoryNotificationChannel,
  NotificationManager,
  SlackNotificationChannel,
  SmsNotificationChannel,
} from "@tarvajs/async";

const notifications = new NotificationManager()
  .register(new MailNotificationChannel(mailer))
  .register(new DatabaseNotificationChannel(db))
  .register(new MemoryNotificationChannel())
  .register(new SlackNotificationChannel(process.env.SLACK_WEBHOOK_URL))
  .register(new SmsNotificationChannel());

await notifications.send(user, {
  type: "invoice.paid",
  via: () => ["mail", "database"],
  toMail: (u) => ({
    to: [u.email!],
    subject: "Invoice #1042 Paid",
    text: "Thank you for your payment.",
  }),
  toDatabase: () => ({ invoiceId: 1042 }),
});
```
:::

## Testing with `MailFake` & `NotificationFake`

Intercept outbound messages in tests and assert recipients, subjects, and notification types without touching an SMTP server or webhook:

:::tabs
```java Java 27
try (var mail = MailFake.on(app)) {
    Mail.to("ada@tarva.dev").send(
        Mail.message().subject("Welcome").text("Hi Ada"));

    mail.assertSentTo("ada@tarva.dev", e -> e.subject().equals("Welcome"));
    mail.assertNothingQueued();
}
```
```ts TypeScript
import { MailFake, NotificationFake } from "@tarvajs/async";

const mail = new MailFake();
await mail.send({ to: ["ada@tarva.dev"], subject: "Welcome", text: "Hi Ada" });
mail.assertSent((m) => m.subject === "Welcome");

const notify = new NotificationFake();
await notify.send(user, invoicePaidNotification);
notify.assertSentTo(user.id, "invoice.paid");
```
:::
