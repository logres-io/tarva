package io.belac.larajava.mail;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// Minimal RFC 5322 / MIME encoder used by [SesMailer] when attachments or custom headers require
/// raw MIME delivery.
final class MimeBuilder {

  private MimeBuilder() {}

  static byte[] build(Email email) {
    String mixedBoundary = "lj-mixed-" + UUID.randomUUID().toString().replace("-", "");
    String altBoundary = "lj-alt-" + UUID.randomUUID().toString().replace("-", "");
    StringBuilder sb = new StringBuilder(512);
    sb.append("From: ").append(email.from().formatted()).append("\r\n");
    if (!email.to().isEmpty()) {
      sb.append("To: ").append(joinAddresses(email.to())).append("\r\n");
    }
    if (!email.cc().isEmpty()) {
      sb.append("Cc: ").append(joinAddresses(email.cc())).append("\r\n");
    }
    if (!email.replyTo().isEmpty()) {
      sb.append("Reply-To: ").append(joinAddresses(email.replyTo())).append("\r\n");
    }
    sb.append("Subject: ").append(sanitizeHeader(email.subject())).append("\r\n");
    sb.append("MIME-Version: 1.0\r\n");
    for (Map.Entry<String, String> h : email.headers().entrySet()) {
      sb.append(sanitizeHeader(h.getKey()))
          .append(": ")
          .append(sanitizeHeader(h.getValue()))
          .append("\r\n");
    }
    sb.append("Content-Type: multipart/mixed; boundary=\"").append(mixedBoundary).append("\"\r\n\r\n");

    // Body part (alternative if both text and html exist)
    sb.append("--").append(mixedBoundary).append("\r\n");
    if (email.html() != null && email.text() != null) {
      sb.append("Content-Type: multipart/alternative; boundary=\"")
          .append(altBoundary)
          .append("\"\r\n\r\n");
      sb.append("--").append(altBoundary).append("\r\n");
      sb.append("Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n");
      sb.append(Base64.getMimeEncoder().encodeToString(email.text().getBytes(StandardCharsets.UTF_8)))
          .append("\r\n");
      sb.append("--").append(altBoundary).append("\r\n");
      sb.append("Content-Type: text/html; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n");
      sb.append(Base64.getMimeEncoder().encodeToString(email.html().getBytes(StandardCharsets.UTF_8)))
          .append("\r\n");
      sb.append("--").append(altBoundary).append("--\r\n");
    } else if (email.html() != null) {
      sb.append("Content-Type: text/html; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n");
      sb.append(Base64.getMimeEncoder().encodeToString(email.html().getBytes(StandardCharsets.UTF_8)))
          .append("\r\n");
    } else {
      String text = email.text() == null ? "" : email.text();
      sb.append("Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n");
      sb.append(Base64.getMimeEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))
          .append("\r\n");
    }

    for (MailAttachment att : email.attachments()) {
      sb.append("--").append(mixedBoundary).append("\r\n");
      sb.append("Content-Type: ")
          .append(sanitizeHeader(att.contentType()))
          .append("; name=\"")
          .append(sanitizeHeader(att.filename()))
          .append("\"\r\n");
      String disposition = att.inline() ? "inline" : "attachment";
      sb.append("Content-Disposition: ")
          .append(disposition)
          .append("; filename=\"")
          .append(sanitizeHeader(att.filename()))
          .append("\"\r\n");
      if (att.contentId() != null) {
        sb.append("Content-ID: <").append(sanitizeHeader(att.contentId())).append(">\r\n");
      }
      sb.append("Content-Transfer-Encoding: base64\r\n\r\n");
      sb.append(Base64.getMimeEncoder().encodeToString(att.data())).append("\r\n");
    }
    sb.append("--").append(mixedBoundary).append("--\r\n");
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static String joinAddresses(List<Address> addresses) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < addresses.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(addresses.get(i).formatted());
    }
    return sb.toString();
  }

  private static String sanitizeHeader(String value) {
    return value.replace("\r", "").replace("\n", "");
  }
}
