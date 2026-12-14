package dev.seroni.queue;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.httpclient.FakeResponse;
import dev.seroni.httpclient.HttpFake;
import dev.seroni.json.Json;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class SqsQueueDriverTest {

  @Test
  void pushesPopsReleasesDeletesAndMeasuresQueueSizeWithSigV4() {
    Instant now = Instant.parse("2026-12-13T10:00:00Z");
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "AWS_ACCESS_KEY_ID", "AKIAIOSFODNN7EXAMPLE",
                        "AWS_SECRET_ACCESS_KEY", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
                        "AWS_DEFAULT_REGION", "us-east-1",
                        "SQS_PREFIX", "https://sqs.us-east-1.amazonaws.com/123456789012",
                        "SQS_ENDPOINT", "https://sqs.test")))
            .withClock(InstantSource.fixed(now))
            .build()) {
      HttpFake http = HttpFake.on(app);
      String envelope =
          Json.string(
              Map.of(
                  "job", "mail.send",
                  "payload", "{\"email\":\"a@b.com\"}",
                  "created_at", now.toEpochMilli()));

      List<String> deletedReceipts = new java.util.ArrayList<>();
      int[] receiveCount = new int[] {0};
      http.respond(
          "https://sqs.test/",
          HttpFake.callback(
              req -> {
                String target = req.headers().get("X-Amz-Target");
                assertThat(req.headers().get("Authorization")).startsWith("AWS4-HMAC-SHA256 ");
                @SuppressWarnings("unchecked")
                Map<String, Object> reqJson =
                    req.body().length > 0 ? Json.read(req.body(), Map.class) : Map.of();
                return switch (target) {
                  case "AmazonSQS.SendMessage" -> FakeResponse.json(Map.of("MessageId", "msg-1"));
                  case "AmazonSQS.ReceiveMessage" -> {
                    assertThat(reqJson.get("WaitTimeSeconds")).isEqualTo(20);
                    int n = ++receiveCount[0];
                    yield FakeResponse.json(
                        Map.of(
                            "Messages",
                            List.of(
                                Map.of(
                                    "MessageId", "msg-1",
                                    "ReceiptHandle", "rh-" + n,
                                    "Body", envelope,
                                    "Attributes",
                                        Map.of("ApproximateReceiveCount", Integer.toString(n + 1))))));
                  }
                  case "AmazonSQS.DeleteMessage" -> {
                    deletedReceipts.add(String.valueOf(reqJson.get("ReceiptHandle")));
                    yield FakeResponse.json(Map.of());
                  }
                  case "AmazonSQS.GetQueueAttributes" ->
                      FakeResponse.json(Map.of("Attributes", Map.of("ApproximateNumberOfMessages", "7")));
                  default -> FakeResponse.json(Map.of());
                };
              }));

      app.run(
          () -> {
            QueueDriver sqs = Queue.driver("sqs");
            assertThat(sqs.driverName()).isEqualTo("sqs");
            String id = sqs.push("default", "mail.send", "{\"email\":\"a@b.com\"}", now, null);
            assertThat(id).isEqualTo("msg-1");
            assertThat(sqs.size("default")).isEqualTo(7L);

            QueuedJob attempt2 = sqs.pop("default", Duration.ofSeconds(60));
            QueuedJob attempt3 = sqs.pop("default", Duration.ofSeconds(60));
            assertThat(attempt2).isNotNull();
            assertThat(attempt3).isNotNull();
            assertThat(attempt2.attempts()).isEqualTo(2);
            assertThat(attempt3.attempts()).isEqualTo(3);
            assertThat(attempt2.name()).isEqualTo("mail.send");
            // Concurrent redeliveries keep distinct receipt handles keyed by (id, attempts)
            sqs.delete(attempt2);
            sqs.delete(attempt3);
            assertThat(deletedReceipts).containsExactly("rh-1", "rh-2");
          });
    }
  }
}
