package dev.seroni.queue;

import dev.seroni.ValueBased;
import dev.seroni.aws.AwsCredentials;
import dev.seroni.aws.AwsSigV4;
import dev.seroni.http.Method;
import dev.seroni.httpclient.ClientResponse;
import dev.seroni.httpclient.Http;
import dev.seroni.json.Json;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// AWS SQS [QueueDriver] using the SQS JSON 1.0 protocol signed with [AwsSigV4] over Seroni's
/// virtual-thread [Http] client (zero third-party SDK dependencies).
public final class SqsQueueDriver implements QueueDriver {

  @ValueBased
  private record ReceiptEntry(String receiptHandle, long expiresAtMs) {}

  private final AwsCredentials credentials;
  private final String endpoint;
  private final String queuePrefix;
  private final InstantSource clock;
  private final int waitTimeSeconds;
  private final ConcurrentHashMap<String, Integer> waitTimeOverrides = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, ReceiptEntry> receiptHandles = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, FailedJob> failed = new ConcurrentHashMap<>();

  public SqsQueueDriver(AwsCredentials credentials, String queuePrefix, InstantSource clock) {
    this(
        credentials,
        "https://sqs." + credentials.region() + ".amazonaws.com",
        queuePrefix,
        clock,
        20);
  }

  public SqsQueueDriver(
      AwsCredentials credentials, String endpoint, String queuePrefix, InstantSource clock) {
    this(credentials, endpoint, queuePrefix, clock, 20);
  }

  public SqsQueueDriver(
      AwsCredentials credentials,
      String endpoint,
      String queuePrefix,
      InstantSource clock,
      int waitTimeSeconds) {
    this.credentials = credentials;
    this.endpoint = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
    this.queuePrefix =
        queuePrefix.endsWith("/") ? queuePrefix.substring(0, queuePrefix.length() - 1) : queuePrefix;
    this.clock = clock;
    this.waitTimeSeconds = Math.max(0, Math.min(20, waitTimeSeconds));
  }

  /// Overrides SQS long-poll `WaitTimeSeconds` (0..20) for a specific queue (useful when one worker
  /// shares multiple priority queues and needs shorter polls on higher-priority queues).
  public SqsQueueDriver waitTime(String queue, int seconds) {
    waitTimeOverrides.put(queue, Math.max(0, Math.min(20, seconds)));
    return this;
  }

  @Override
  public String driverName() {
    return "sqs";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    Instant now = clock.instant();
    long delaySecs = Math.max(0L, Math.min(900L, Duration.between(now, availableAt).getSeconds()));
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("job", jobName);
    envelope.put("payload", payloadJson);
    envelope.put("created_at", now.toEpochMilli());
    if (retryUntil != null) {
      envelope.put("retry_until", retryUntil.toEpochMilli());
    }

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("QueueUrl", queueUrl(queue));
    body.put("MessageBody", Json.string(envelope));
    if (delaySecs > 0) {
      body.put("DelaySeconds", (int) delaySecs);
    }
    Map<String, Object> res = call("SendMessage", body);
    Object msgId = res.get("MessageId");
    return msgId != null ? msgId.toString() : UUID.randomUUID().toString();
  }

  @Override
  @SuppressWarnings("unchecked")
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("QueueUrl", queueUrl(queue));
    body.put("MaxNumberOfMessages", 1);
    int visibilitySecs = (int) Math.max(1L, retryAfter.getSeconds());
    body.put("VisibilityTimeout", visibilitySecs);
    body.put("WaitTimeSeconds", waitTimeOverrides.getOrDefault(queue, waitTimeSeconds));
    body.put("MessageSystemAttributeNames", List.of("ApproximateReceiveCount"));

    Map<String, Object> res = call("ReceiveMessage", body);
    Object msgsObj = res.get("Messages");
    if (!(msgsObj instanceof List<?> msgs) || msgs.isEmpty()) {
      return null;
    }
    Map<String, Object> msg = (Map<String, Object>) msgs.getFirst();
    String id = String.valueOf(msg.get("MessageId"));
    String receipt = String.valueOf(msg.get("ReceiptHandle"));
    String rawBody = String.valueOf(msg.get("Body"));

    int attempts = 1;
    if (msg.get("Attributes") instanceof Map<?, ?> attrs) {
      Object recv = attrs.get("ApproximateReceiveCount");
      if (recv != null) {
        try {
          attempts = Math.max(1, Integer.parseInt(recv.toString()));
        } catch (NumberFormatException ignored) {
        }
      }
    }
    long nowMs = clock.instant().toEpochMilli();
    sweepExpiredReceipts(nowMs);
    receiptHandles.put(receiptKey(id, attempts), new ReceiptEntry(receipt, nowMs + visibilitySecs * 1000L));

    Map<String, Object> env = Json.read(rawBody.getBytes(StandardCharsets.UTF_8), Map.class);
    String jobName = String.valueOf(env.get("job"));
    String payloadJson = String.valueOf(env.get("payload"));
    Instant createdAt =
        env.get("created_at") instanceof Number n
            ? Instant.ofEpochMilli(n.longValue())
            : clock.instant();
    Instant retryUntil =
        env.get("retry_until") instanceof Number n ? Instant.ofEpochMilli(n.longValue()) : null;

    return new QueuedJob(
        id, queue, jobName, payloadJson, attempts, 0, createdAt, clock.instant(), retryUntil);
  }

  @Override
  public void delete(QueuedJob job) {
    ReceiptEntry entry = receiptHandles.remove(receiptKey(job.id(), job.attempts()));
    if (entry == null) {
      return;
    }
    call(
        "DeleteMessage",
        Map.of("QueueUrl", queueUrl(job.queue()), "ReceiptHandle", entry.receiptHandle()));
  }

  @Override
  public void release(QueuedJob job, Duration delay, int exceptions) {
    ReceiptEntry entry = receiptHandles.remove(receiptKey(job.id(), job.attempts()));
    if (entry == null) {
      return;
    }
    int visibility = (int) Math.max(0L, Math.min(43_200L, delay.getSeconds()));
    call(
        "ChangeMessageVisibility",
        Map.of(
            "QueueUrl", queueUrl(job.queue()),
            "ReceiptHandle", entry.receiptHandle(),
            "VisibilityTimeout", visibility));
  }

  private static String receiptKey(String id, int attempts) {
    return id + ":" + attempts;
  }

  private void sweepExpiredReceipts(long nowMs) {
    if (receiptHandles.size() < 64) {
      return;
    }
    receiptHandles.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
  }

  @Override
  public void fail(QueuedJob job, Throwable error) {
    delete(job);
    String uuid = UUID.randomUUID().toString();
    failed.put(
        uuid,
        new FailedJob(
            uuid,
            driverName(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            error.getClass().getName() + ": " + error.getMessage(),
            clock.instant()));
  }

  @Override
  @SuppressWarnings("unchecked")
  public long size(String queue) {
    Map<String, Object> res =
        call(
            "GetQueueAttributes",
            Map.of(
                "QueueUrl", queueUrl(queue),
                "AttributeNames", List.of("ApproximateNumberOfMessages")));
    if (res.get("Attributes") instanceof Map<?, ?> attrs) {
      Object count = attrs.get("ApproximateNumberOfMessages");
      if (count != null) {
        return Long.parseLong(count.toString());
      }
    }
    return 0L;
  }

  @Override
  public void clear(String queue) {
    call("PurgeQueue", Map.of("QueueUrl", queueUrl(queue)));
  }

  @Override
  public List<FailedJob> failedJobs() {
    List<FailedJob> list = new ArrayList<>(failed.values());
    list.sort(Comparator.comparing(FailedJob::failedAt).reversed());
    return List.copyOf(list);
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    return failed.get(uuid);
  }

  @Override
  public boolean retryFailed(String uuid) {
    FailedJob removed = failed.remove(uuid);
    if (removed == null) {
      return false;
    }
    push(removed.queue(), removed.name(), removed.payloadJson(), clock.instant(), null);
    return true;
  }

  @Override
  public boolean forgetFailed(String uuid) {
    return failed.remove(uuid) != null;
  }

  @Override
  public long flushFailed() {
    long count = failed.size();
    failed.clear();
    return count;
  }

  private String queueUrl(String queue) {
    if (queue.startsWith("http://") || queue.startsWith("https://")) {
      return queue;
    }
    return queuePrefix + "/" + queue;
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> call(String action, Map<String, Object> body) {
    byte[] payload = Json.bytes(body);
    URI uri = URI.create(endpoint + "/");
    Map<String, String> extra = new LinkedHashMap<>();
    extra.put("Content-Type", "application/x-amz-json-1.0");
    extra.put("X-Amz-Target", "AmazonSQS." + action);
    Map<String, String> signed =
        AwsSigV4.signHeaders(Method.POST, uri, extra, payload, credentials, "sqs", clock.instant());

    ClientResponse res =
        Http.headers(signed).body(payload, "application/x-amz-json-1.0").post(uri.toString());
    if (!res.successful()) {
      throw new QueueException("SQS " + action + " failed with HTTP " + res.status() + ": " + res.text());
    }
    if (res.body().length == 0) {
      return Map.of();
    }
    return res.json(Map.class);
  }
}
