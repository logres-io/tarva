package io.belac.larajava.mail;

import io.belac.larajava.aws.AwsCredentials;
import io.belac.larajava.aws.AwsSigV4;
import io.belac.larajava.http.Method;
import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import io.belac.larajava.json.Json;
import java.net.URI;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/// AWS SES v2 mailer (`POST /v2/email/outbound-emails`) signed with [AwsSigV4] over Larajava's
/// virtual-thread [Http] client. Uses SES `Simple` JSON payloads for HTML/text mail and `Raw` MIME
/// payloads when attachments or custom headers are present.
public final class SesMailer implements Mailer {

  private final AwsCredentials credentials;
  private final String endpoint;
  private final InstantSource clock;

  public SesMailer(AwsCredentials credentials, InstantSource clock) {
    this(credentials, "https://email." + credentials.region() + ".amazonaws.com", clock);
  }

  public SesMailer(AwsCredentials credentials, String endpoint, InstantSource clock) {
    this.credentials = credentials;
    this.endpoint = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
    this.clock = clock;
  }

  @Override
  public String mailerName() {
    return "ses";
  }

  @Override
  public SentMessage send(Email email) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("FromEmailAddress", email.from().formatted());

    Map<String, Object> dest = new LinkedHashMap<>();
    if (!email.to().isEmpty()) {
      dest.put("ToAddresses", formatAddresses(email.to()));
    }
    if (!email.cc().isEmpty()) {
      dest.put("CcAddresses", formatAddresses(email.cc()));
    }
    if (!email.bcc().isEmpty()) {
      dest.put("BccAddresses", formatAddresses(email.bcc()));
    }
    payload.put("Destination", dest);

    if (!email.replyTo().isEmpty()) {
      payload.put("ReplyToAddresses", formatAddresses(email.replyTo()));
    }

    if (email.attachments().isEmpty() && email.headers().isEmpty()) {
      Map<String, Object> body = new LinkedHashMap<>();
      if (email.html() != null) {
        body.put("Html", Map.of("Data", email.html(), "Charset", "UTF-8"));
      }
      if (email.text() != null) {
        body.put("Text", Map.of("Data", email.text(), "Charset", "UTF-8"));
      }
      Map<String, Object> simple = new LinkedHashMap<>();
      simple.put("Subject", Map.of("Data", email.subject(), "Charset", "UTF-8"));
      simple.put("Body", body);
      payload.put("Content", Map.of("Simple", simple));
    } else {
      byte[] rawMime = MimeBuilder.build(email);
      payload.put("Content", Map.of("Raw", Map.of("Data", Base64.getEncoder().encodeToString(rawMime))));
    }

    if (!email.tags().isEmpty()) {
      List<Map<String, String>> tags = new ArrayList<>(email.tags().size());
      for (String tag : email.tags()) {
        tags.add(Map.of("Name", "tag", "Value", tag));
      }
      payload.put("EmailTags", tags);
    }

    byte[] jsonBytes = Json.bytes(payload);
    String url = endpoint + "/v2/email/outbound-emails";
    Map<String, String> signedHeaders =
        AwsSigV4.signHeaders(
            Method.POST,
            URI.create(url),
            Map.of("Content-Type", "application/json"),
            jsonBytes,
            credentials,
            "ses",
            clock.instant());

    ClientResponse response =
        Http.headers(signedHeaders).body(jsonBytes, "application/json").post(url);
    if (!response.successful()) {
      throw new MailException(
          "AWS SES returned HTTP " + response.status() + ": " + response.text());
    }
    String messageId = extractMessageId(response.body());
    return new SentMessage(messageId, email, mailerName(), clock.instant());
  }

  private static List<String> formatAddresses(List<Address> addresses) {
    List<String> out = new ArrayList<>(addresses.size());
    for (Address a : addresses) {
      out.add(a.formatted());
    }
    return out;
  }

  private static String extractMessageId(byte[] body) {
    if (body.length == 0) {
      return "ses-" + UUID.randomUUID();
    }
    try {
      JsonNode node = Json.tree(body);
      JsonNode id = node.get("MessageId");
      if (id != null && !id.asString("").isEmpty()) {
        return id.asString("");
      }
    } catch (RuntimeException ignored) {
      // Fall back to generated ID when response is not JSON.
    }
    return "ses-" + UUID.randomUUID();
  }
}
