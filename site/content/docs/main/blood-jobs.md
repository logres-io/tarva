---
title: Tarva Blood: Jobs, Mail and Notifications
lead: The queue and the schedule, mail, notifications, and actors for longer workflows.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Jobs

Put slow work in a job, so that the visitor does not wait for it. `dispatch` saves the job in the database, and a worker runs it:

```blood
tarva.dispatch<User>("welcome", user)?
tarva.dispatch<User>("ask-for-review", user, tarva.JobOptions { delay_secs: 86_400, max_attempts: 5 })?
```

One layer in `jobs.blood` handles them all, by name:

```blood
pub layer AppJobs: tarva.Jobs needs { sql.Db, std.sys.Clock, tarva.Mailer } {
    fn handle(name: str, payload: str) fails { tarva.JobFailed, http.Answered } {
        match name {
            "tarva.mail" => tarva.send_queued_mail(payload)?,
            "welcome" => {
                let user = tarva.job_payload<User>(payload)?
                let mail = tarva.Mail { to: user.email.clone(), subject: "Welcome", text: "Hello ${user.name}\n" }
                tarva.Mailer.send(mail) catch { e => fail tarva.JobFailed { reason: e.reason.clone() } }
            },
            _ => fail tarva.JobFailed { reason: "no such job: $name" },
        }
    }
}
```

Start a worker with `tarva queue:work`, or `dist/my-app queue:work` on a server. Run it in a process of its own, under a supervisor, since a trap in a job ends the process.

- A job that fails is tried 3 times. The first wait is 5 seconds, and each further one is twice as long, up to an hour. `JobOptions` changes the tries, the first wait (`backoff_secs`) and the delay.
- After the last try it moves to the failed jobs. `queue:failed` lists them, and `queue:retry 42` queues one again.
- **A job can run twice**: when its worker dies, or when it takes over 90 seconds and another worker picks it up. Make a repeat harmless, and split long work into several jobs.


## Schedule

List what runs by the clock in `jobs.blood`. The five fields are those of cron, in UTC:

```blood
pub fn schedule() -> Vec<tarva.Scheduled> {
    [
        tarva.Scheduled { cron: "0 * * * *", job: "prune" },       // every hour
        tarva.Scheduled { cron: "30 6 * * 1", job: "week-report" }, // Mondays at 06:30
    ]
}
```

`tarva schedule:work` queues each job when its time comes, so a queue worker must run too. If cron already runs on the server, call `schedule:run` from it every minute instead. Several servers can run the schedule: each time is still queued once. After a break, a job that was missed is queued once.


## Mail

`tarva.queue_mail(mail)?` sends mail from a job, and `tarva.Mailer.send(mail)?` sends it at once. Choose how where the worker starts: `Mailer.Ses(config)` for Amazon SES, `Mailer.Smtp(config)`, or `Mailer.Log`, which prints it. New projects print mail until `MAIL_HOST` is set.

`SmtpConfig.from_env()` reads `MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM_ADDRESS`, `MAIL_USERNAME`, `MAIL_PASSWORD` and `MAIL_ENCRYPTION`:

| `MAIL_ENCRYPTION` | Meaning | Used when it is not set |
|---|---|---|
| `starttls` (or `tls`) | Encrypts after connecting, and refuses a server that cannot | On port 587 |
| `ssl` (or `smtps`) | Encrypted from the start | On port 465 |
| `none` | Not encrypted: for a relay on this machine or a private network | On any other port |

The server needs TLS 1.3 and a certificate for the name in `MAIL_HOST` that this machine trusts. A password is never sent without encryption, except to the machine itself. `Mailer.Ses` uses HTTPS and the `AWS_*` variables. A `tarva.Mail` takes an `html` part beside its `text`.

## Notifications

`tarva.notify` adds a notification to the user's list in the app, and queues an email with it if you pass one:

```blood
let mail = tarva.Mail { to: user.email.clone(), subject: "Your order shipped", text: "Order ${order.id} is on its way.\n" }
tarva.notify<Order>(user.id, "order.shipped", order, .Some(mail))?
```

Both are saved together, so inside `tarva.transaction` they happen only if it commits. Leave the email out for the list alone, or call `tarva.queue_mail(mail)?` for email alone.

| Function | What it does |
|---|---|
| `notifications(user_id, page)` | One page of the list, newest first. `notifications(user_id, page, 15, true)` has only the unread ones |
| `unread_notifications(user_id)` | How many are unread, for a badge |
| `read_notification(user_id, id)`, `read_all_notifications(user_id)` | Marks them as read |
| `delete_notification(user_id, id)`, `delete_notifications(user_id)` | Deletes one, or all of them |
| `prune_notifications(90)` | Deletes those read more than 90 days ago. Run it on a schedule |

A user who asks for somebody else's notification gets a 404. As JSON, a notification has `id`, `user_id`, `type`, `data`, `read_at` and `created_at`; in Blood, `notification.read<Order>()?` gives the data back. To update an open page at once, also call `tarva.broadcast`.

The queue sends the mail, in a job named `tarva.mail`. New projects handle it. In an older one, add this line to `jobs.blood`:

```blood
"tarva.mail" => tarva.send_queued_mail(payload)?,
```

A queued mail waits in the database as plain text, so do not queue one that holds a password reset link: make the link in a job, as the accounts app does. There are no Slack or SMS channels.

## Actors and Workflows

The separate [`blood-actor`](https://github.com/logres-io/blood-actor) package keeps small pieces of state, such as one order, in your database. An actor handles one message at a time, however many servers run, and its state, messages, timers and outside calls are saved together:

```blood
@derive(std.Json, Default)
pub struct Order { step: str }

@derive(std.Json)
pub enum OrderMsg { Place { cents: i64 }, Charged, Expired }

impl actor.Actor<OrderMsg, str> for Order {
    fn kind(_probe: Option<Order>) -> str { "order" }

    fn receive(mut me: Order, message: OrderMsg, mut ctx: actor.Context) -> str fails { actor.Refused } {
        match message {
            .Place { cents } => {
                me.step = "charging"
                ctx.effect<i64>("charge", cents)
                ctx.tell<Order, OrderMsg, str>(ctx.id, OrderMsg.Expired, 86_400_000)
            },
            .Charged => { if me.step == "charging" { me.step = "paid" } },
            .Expired => { if me.step == "charging" { me.step = "expired" } },
        }
        me.step.clone()
    }
}
```

`receive` cannot do I/O: the compiler refuses it. A message changes its actor once, even if a worker is killed. An outside call happens at least once, always with the same key, so use services that accept an idempotency key. The [package's README](https://github.com/logres-io/blood-actor) has the rest.
