package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable rendered email message ready for delivery by a [Mailer].
@ValueBased
public record Email(
    Address from,
    List<Address> to,
    List<Address> cc,
    List<Address> bcc,
    List<Address> replyTo,
    String subject,
    @Nullable String html,
    @Nullable String text,
    List<MailAttachment> attachments,
    Map<String, String> headers,
    List<String> tags) {

  public Email {
    to = List.copyOf(to);
    cc = List.copyOf(cc);
    bcc = List.copyOf(bcc);
    replyTo = List.copyOf(replyTo);
    attachments = List.copyOf(attachments);
    headers = Map.copyOf(headers);
    tags = List.copyOf(tags);
    if (to.isEmpty() && cc.isEmpty() && bcc.isEmpty()) {
      throw new IllegalArgumentException("email must have at least one recipient (to, cc, or bcc)");
    }
  }

  public boolean hasRecipient(String emailAddress) {
    for (Address a : to) {
      if (a.email().equalsIgnoreCase(emailAddress)) {
        return true;
      }
    }
    for (Address a : cc) {
      if (a.email().equalsIgnoreCase(emailAddress)) {
        return true;
      }
    }
    for (Address a : bcc) {
      if (a.email().equalsIgnoreCase(emailAddress)) {
        return true;
      }
    }
    return false;
  }
}
