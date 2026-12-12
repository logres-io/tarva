# Design: Mail & Notifications (phase 8a)

Reference: Laravel Go (`go.laravel.com/mail`), Laravel Rust (`laravel::mail`), and Laravel PHP
(`Illuminate\Mail`, `Illuminate\Notifications`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads via `Http`; SLF4J structured key-value logging (never logging email bodies, API keys, or
webhook secrets); no `ThreadLocal`; no reflection/classpath scanning for wiring; no mocks.

## Shared AWS SigV4 (`larajava-core`, package `io.belac.larajava.aws`)

- `AwsCredentials(String accessKeyId, String secretAccessKey, @Nullable String sessionToken, String region)`
- `AwsSigV4.signHeaders(Method, URI, Map<String, String> headers, byte[] payload, AwsCredentials, String service, Instant now)`
- `AwsSigV4.presignUrl(Method, URI, Duration expiresIn, AwsCredentials, String service, Instant now)`

## Mail (`larajava-core`, package `io.belac.larajava.mail`)

### Configuration

| Variable | Config Key | Default | Notes |
|---|---|---|---|
| `MAIL_MAILER` | `mail.mailer` | `log` | Default mailer (`log`, `array`, `discard`, `resend`, `ses`, `failover`) |
| `MAIL_FROM_ADDRESS` | `mail.from.address` | `hello@example.com` | Default sender address |
| `MAIL_FROM_NAME` | `mail.from.name` | `APP_NAME` | Default sender display name |
| `MAIL_FAILOVER_MAILERS` | `mail.failover_mailers` | `resend,log` / `ses,log` / `log` | Ordered failover chain |
| `RESEND_API_KEY` | `resend.api_key` | `""` | Resend Bearer API key |
| `RESEND_BASE_URL` | `resend.base_url` | `https://api.resend.com` | Resend API base URL |
| `AWS_ACCESS_KEY_ID` | `aws.access_key_id` | `""` | AWS credentials for SES |
| `AWS_SECRET_ACCESS_KEY` | `aws.secret_access_key` | `""` | AWS secret key for SES |
| `AWS_SESSION_TOKEN` | `aws.session_token` | `""` | Optional STS token |
| `AWS_REGION` | `aws.region` | `us-east-1` | AWS region |
| `AWS_SES_ENDPOINT` | `aws.ses.endpoint` | `https://email.<region>.amazonaws.com` | Optional SES override |

### Types & API

- `Address`, `MailAttachment`, `Email`, `SentMessage`, `SentMail` (`@ValueBased` records).
- `MailMessage`: fluent message builder (`from`, `to`, `cc`, `bcc`, `replyTo`, `subject`, `html`,
  `text`, `view` via `Views.render`, `textView`, `attach`, `header`, `tag`).
- `Mailable`: `@FunctionalInterface` (`MailMessage build()`) for strongly typed reusable emails.
- `PendingMail`: `Mail.to(...)` / `Mail.cc(...)` / `Mail.bcc(...)` / `Mail.mailer(name)` supporting
  `send(Mailable|MailMessage)`, `queue(Mailable|MailMessage)`, `later(Duration, Mailable|MailMessage)`.
- `QueuedMailJob`: `@ValueBased` job payload automatically registered on `QueueManager` so queued
  mail inherits `AfterCommit`, retries, backoff, and `QueueFake`.
- `Mailer` transports: `LogMailer`, `ArrayMailer`, `DiscardMailer`, `ResendMailer`, `SesMailer`
  (SES v2 Simple & Raw MIME with SigV4), `FailoverMailer`.
- `MailManager` (`ServiceKey<MailManager> KEY`, auto-booted in `ApplicationBuilder`) & `Mail` facade.
- `MailFake` (`AutoCloseable`): intercepts sent and queued mail (respecting `AfterCommit`),
  assertions `assertSent`, `assertSentTo`, `assertSentTimes`, `assertQueued`, `assertNotSent`,
  `assertNothingSent`, `assertNothingQueued`.

## Notifications (`larajava-core`, `io.belac.larajava.notification` + `larajava-database`, `io.belac.larajava.database.notification`)

- `Notifiable` interface (`notifiableType`, `notifiableId`, `routeNotificationFor(channel)`) and
  `AnonymousNotifiable` (`Notify.route("mail", ...)`).
- `Notification` interface (`via(Notifiable)`, `toMail`, `toDatabase`, `toSlack`, `notificationType`).
- `SlackMessage` (`@ValueBased` record) for Slack webhook payloads.
- `NotificationChannel` interface + built-in `MailNotificationChannel` (`"mail"`),
  `SlackNotificationChannel` (`"slack"` via `Http`), `MemoryNotificationChannel` (`"database"` default).
- `NotificationManager` (`ServiceKey<NotificationManager> KEY`, auto-booted in `ApplicationBuilder`)
  & `Notify` static facade (`Notify.send`, `Notify.sendAfterCommit`, `Notify.route`).
- `NotificationFake` (`AutoCloseable`): `assertSentTo`, `assertSentToTimes`, `assertSentOnChannel`,
  `assertNotSentTo`, `assertNothingSent`.
- Database (`larajava-database`): `NotificationSchema.createTable()` (`notifications` table with
  UUID PK, `type`, `notifiable_type`, `notifiable_id`, `data`, `read_at_ms`, `created_at_ms`),
  `DatabaseNotification`, `DatabaseNotificationChannel` (`forNotifiable`, `unreadFor`, `markAsRead`,
  `markAllAsRead`, `delete`), `DatabaseNotifications.boot/channel`.
