package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.util.Base64;
import org.jspecify.annotations.Nullable;

/// JSON-serializable attachment payload inside [QueuedMailJob].
@ValueBased
public record QueuedMailAttachment(
    String filename,
    String base64Data,
    String contentType,
    boolean inline,
    @Nullable String contentId) {

  static QueuedMailAttachment from(MailAttachment att) {
    return new QueuedMailAttachment(
        att.filename(),
        Base64.getEncoder().encodeToString(att.data()),
        att.contentType(),
        att.inline(),
        att.contentId());
  }

  MailAttachment toAttachment() {
    return new MailAttachment(
        filename, Base64.getDecoder().decode(base64Data), contentType, inline, contentId);
  }
}
