package io.belac.larajava.mail;

import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import io.belac.larajava.json.Json;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/// Resend API mailer (`POST /emails`) over Larajava's virtual-thread [Http] client.
public final class ResendMailer implements Mailer {

  public static final String DEFAULT_BASE_URL = "https://api.resend.com";

  private final String apiKey;
  private final String baseUrl;
  private final InstantSource clock;

  public ResendMailer(String apiKey, InstantSource clock) {
    this(apiKey, DEFAULT_BASE_URL, clock);
  }

  public ResendMailer(String apiKey, String baseUrl, InstantSource clock) {
    if (apiKey.isBlank()) {
      throw new IllegalArgumentException("RESEND_API_KEY must not be blank");
    }
    this.apiKey = apiKey;
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.clock = clock;
  }

  @Override
  public String mailerName() {
    return "resend";
  }

  @Override
  public SentMessage send(Email email) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("from", email.from().formatted());
    body.put("to", formatAddresses(email.to()));
    if (!email.cc().isEmpty()) {
      body.put("cc", formatAddresses(email.cc()));
    }
    if (!email.bcc().isEmpty()) {
      body.put("bcc", formatAddresses(email.bcc()));
    }
    if (!email.replyTo().isEmpty()) {
      body.put("reply_to", formatAddresses(email.replyTo()));
    }
    body.put("subject", email.subject());
    if (email.html() != null) {
      body.put("html", email.html());
    }
    if (email.text() != null) {
      body.put("text", email.text());
    }
    if (!email.headers().isEmpty()) {
      body.put("headers", email.headers());
    }
    if (!email.attachments().isEmpty()) {
      List<Map<String, Object>> atts = new ArrayList<>(email.attachments().size());
      for (MailAttachment a : email.attachments()) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("filename", a.filename());
        entry.put("content", Base64.getEncoder().encodeToString(a.data()));
        entry.put("content_type", a.contentType());
        if (a.contentId() != null) {
          entry.put("content_id", a.contentId());
        }
        atts.add(entry);
      }
      body.put("attachments", atts);
    }
    if (!email.tags().isEmpty()) {
      List<Map<String, String>> tags = new ArrayList<>(email.tags().size());
      for (String tag : email.tags()) {
        tags.add(Map.of("name", "tag", "value", tag));
      }
      body.put("tags", tags);
    }

    ClientResponse response = Http.token(apiKey).acceptJson().json(body).post(baseUrl + "/emails");
    if (!response.successful()) {
      throw new MailException(
          "Resend API returned HTTP " + response.status() + ": " + response.text());
    }
    String messageId = extractId(response.body());
    return new SentMessage(messageId, email, mailerName(), clock.instant());
  }

  private static List<String> formatAddresses(List<Address> addresses) {
    List<String> out = new ArrayList<>(addresses.size());
    for (Address a : addresses) {
      out.add(a.formatted());
    }
    return out;
  }

  private static String extractId(byte[] body) {
    if (body.length == 0) {
      return "resend-" + UUID.randomUUID();
    }
    try {
      JsonNode node = Json.tree(body);
      JsonNode id = node.get("id");
      if (id != null && !id.asString("").isEmpty()) {
        return id.asString("");
      }
    } catch (RuntimeException ignored) {
      // Fall back to generated ID when response is not JSON.
    }
    return "resend-" + UUID.randomUUID();
  }
}
