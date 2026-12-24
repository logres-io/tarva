package dev.tarva.mail;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/// Minimal RFC 5322 / MIME encoder used by [SmtpMailer], and by [SesMailer] when attachments or
/// custom headers require raw MIME delivery.
final class MimeBuilder {

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH);

  private MimeBuilder() {}

  static byte[] build(Email email, Instant now) {
    String mixedBoundary = "lj-mixed-" + UUID.randomUUID().toString().replace("-", "");
    String altBoundary = "lj-alt-" + UUID.randomUUID().toString().replace("-", "");
    StringBuilder sb = new StringBuilder(512);
    sb.append("From: ").append(formatted(email.from())).append("\r\n");
    if (!email.to().isEmpty()) {
      sb.append("To: ").append(joinAddresses(email.to())).append("\r\n");
    }
    if (!email.cc().isEmpty()) {
      sb.append("Cc: ").append(joinAddresses(email.cc())).append("\r\n");
    }
    if (!email.replyTo().isEmpty()) {
      sb.append("Reply-To: ").append(joinAddresses(email.replyTo())).append("\r\n");
    }
    sb.append("Subject: ").append(headerText(email.subject())).append("\r\n");
    if (!hasHeader(email, "Date")) {
      sb.append("Date: ").append(DATE.format(now.atOffset(ZoneOffset.UTC))).append("\r\n");
    }
    if (!hasHeader(email, "Message-ID")) {
      String address = email.from().email();
      sb.append("Message-ID: <")
          .append(UUID.randomUUID())
          .append(sanitizeHeader(address.substring(Math.max(0, address.lastIndexOf('@')))))
          .append(">\r\n");
    }
    sb.append("MIME-Version: 1.0\r\n");
    for (Map.Entry<String, String> h : email.headers().entrySet()) {
      sb.append(sanitizeHeader(h.getKey()))
          .append(": ")
          .append(headerText(h.getValue()))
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
          .append("\r\n");
      String disposition = att.inline() ? "inline" : "attachment";
      sb.append("Content-Disposition: ")
          .append(disposition)
          .append("; ")
          .append(filename(att.filename()))
          .append("\r\n");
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
        sb.append(",\r\n ");
      }
      sb.append(formatted(addresses.get(i)));
    }
    return sb.toString();
  }

  private static String formatted(Address address) {
    String name = address.name();
    return name == null || isPlain(name)
        ? address.formatted()
        : headerText(name) + " <" + address.email() + ">";
  }

  private static boolean hasHeader(Email email, String name) {
    return email.headers().keySet().stream().anyMatch(name::equalsIgnoreCase);
  }

  private static boolean isPlain(String text) {
    return text.chars().allMatch(c -> c >= 0x20 && c < 0x7f);
  }

  /// Encodes text that is not plain ASCII as RFC 2047 words of at most 75 characters.
  private static String headerText(String value) {
    String text = sanitizeHeader(value);
    if (isPlain(text)) {
      return text;
    }
    StringBuilder out = new StringBuilder();
    StringBuilder word = new StringBuilder();
    int bytes = 0;
    for (int codePoint : text.codePoints().toArray()) {
      String character = Character.toString(codePoint);
      int length = character.getBytes(StandardCharsets.UTF_8).length;
      if (bytes + length > 45) {
        out.append(encodedWord(word)).append("\r\n ");
        word.setLength(0);
        bytes = 0;
      }
      word.append(character);
      bytes += length;
    }
    return out.append(encodedWord(word)).toString();
  }

  private static String encodedWord(CharSequence word) {
    byte[] bytes = word.toString().getBytes(StandardCharsets.UTF_8);
    return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(bytes) + "?=";
  }

  private static String filename(String value) {
    String name = sanitizeHeader(value);
    String ascii = name.replaceAll("[^\\x20-\\x7e]", "_");
    String plain = "filename=\"" + ascii.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    if (isPlain(name)) {
      return plain;
    }
    String encoded =
        URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
    return plain + ";\r\n filename*=UTF-8''" + encoded;
  }

  private static String sanitizeHeader(String value) {
    return value.replace("\r", "").replace("\n", "");
  }
}
