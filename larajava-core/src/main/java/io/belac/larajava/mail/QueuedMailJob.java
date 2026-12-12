package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Queued job payload automatically registered on [io.belac.larajava.queue.QueueManager] to
/// deliver emails asynchronously via `Mail.to(...).queue(...)` or `.later(...)`.
@ValueBased
public record QueuedMailJob(
    String mailer,
    Address from,
    List<Address> to,
    List<Address> cc,
    List<Address> bcc,
    List<Address> replyTo,
    String subject,
    @Nullable String html,
    @Nullable String text,
    List<QueuedMailAttachment> attachments,
    Map<String, String> headers,
    List<String> tags) {

  public static final String JOB_NAME = "larajava.mail.send";

  public static QueuedMailJob of(String mailer, Email email) {
    List<QueuedMailAttachment> atts = new ArrayList<>(email.attachments().size());
    for (MailAttachment a : email.attachments()) {
      atts.add(QueuedMailAttachment.from(a));
    }
    return new QueuedMailJob(
        mailer,
        email.from(),
        email.to(),
        email.cc(),
        email.bcc(),
        email.replyTo(),
        email.subject(),
        email.html(),
        email.text(),
        atts,
        email.headers(),
        email.tags());
  }

  public Email toEmail() {
    List<MailAttachment> atts = new ArrayList<>(attachments.size());
    for (QueuedMailAttachment a : attachments) {
      atts.add(a.toAttachment());
    }
    return new Email(
        from, to, cc, bcc, replyTo, subject, html, text, atts, headers, tags);
  }
}
