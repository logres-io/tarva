package dev.tarva.queue;

import dev.tarva.ValueBased;
import dev.tarva.aws.AwsCredentials;
import dev.tarva.aws.AwsSigV4;
import dev.tarva.http.Method;
import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
import dev.tarva.json.Json;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// AWS SQS [QueueDriver] using the SQS JSON 1.0 protocol signed with [AwsSigV4] over Tarva's
/// virtual-thread [Http] client (zero third-party SDK dependencies).
public final class SqsQueueDriver implements QueueDriver {

  @ValueBased
  private record ReceiptEntry(String receiptHandle, long expiresAtMs) {}

  private static final Logger LOG = LoggerFactory.getLogger(SqsQueueDriver.class);

  private static final long MAX_DELAY_SECONDS = 900;

  private final AwsCredentials credentials;
  private final String endpoint;
  private final String queuePrefix;
  private final InstantSource clock;
  private final int waitTimeSeconds;
  private final ConcurrentHashMap<String, Integer> waitTimeOverrides = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, ReceiptEntry> receiptHandles = new ConcurrentHashMap<>();
  private volatile QueueDriver failures;
  private volatile boolean failuresInMemory = true;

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
    this.failures = new MemoryQueueDriver(clock);
  }

  /// Keeps failed jobs with another driver, such as a `DatabaseQueueDriver` with a failed-jobs table
  /// of its own. SQS has no place for them: without this they stay in this process's memory and are
  /// lost when it stops.
  public SqsQueueDriver failedJobsIn(QueueDriver driver) {
    this.failures = driver;
    this.failuresInMemory = false;
    return this;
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
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("job", jobName);
    envelope.put("payload", payloadJson);
    envelope.put("created_at", now.toEpochMilli());
    if (availableAt.isAfter(now)) {
      envelope.put("available_at", availableAt.toEpochMilli());
    }
    if (retryUntil != null) {
      envelope.put("retry_until", retryUntil.toEpochMilli());
    }

    return send(queue, Json.string(envelope), Duration.between(now, availableAt));
  }

  /// SQS delays a message by 15 minutes at most; [#pop(String, Duration)] sends a job that arrives
  /// before its time again.
  private String send(String queue, String message, Duration delay) {
    long delaySecs = Math.clamp(delay.plusMillis(999).toSeconds(), 0L, MAX_DELAY_SECONDS);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("QueueUrl", queueUrl(queue));
    body.put("MessageBody", message);
    if (delaySecs > 0) {
      body.put("DelaySeconds", (int) delaySecs);
    }
    Map<String, Object> res = call("SendMessage", body);
    Object msgId = res.get("MessageId");
    return msgId != null ? msgId.toString() : UUID.randomUUID().toString();
  }

  @Override
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    while (true) {
      Map<String, Object> msg = receive(queue, retryAfter);
      if (msg == null) {
        return null;
      }
      String message = String.valueOf(msg.get("Body"));
      @SuppressWarnings("unchecked")
      Map<String, Object> env = Json.read(message.getBytes(StandardCharsets.UTF_8), Map.class);
      if (env.get("available_at") instanceof Number at) {
        Duration early = Duration.between(clock.instant(), Instant.ofEpochMilli(at.longValue()));
        if (early.isPositive()) {
          send(queue, message, early);
          call(
              "DeleteMessage",
              Map.of(
                  "QueueUrl", queueUrl(queue),
                  "ReceiptHandle", String.valueOf(msg.get("ReceiptHandle"))));
          continue;
        }
      }
      return claimed(queue, retryAfter, msg, env);
    }
  }

  @SuppressWarnings("unchecked")
  private @Nullable Map<String, Object> receive(String queue, Duration retryAfter) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("QueueUrl", queueUrl(queue));
    body.put("MaxNumberOfMessages", 1);
    body.put("VisibilityTimeout", (int) Math.max(1L, retryAfter.getSeconds()));
    body.put("WaitTimeSeconds", waitTimeOverrides.getOrDefault(queue, waitTimeSeconds));
    body.put("MessageSystemAttributeNames", List.of("ApproximateReceiveCount"));

    Map<String, Object> res = call("ReceiveMessage", body);
    Object msgsObj = res.get("Messages");
    if (!(msgsObj instanceof List<?> msgs) || msgs.isEmpty()) {
      return null;
    }
    return (Map<String, Object>) msgs.getFirst();
  }

  private QueuedJob claimed(
      String queue, Duration retryAfter, Map<String, Object> msg, Map<String, Object> env) {
    String id = String.valueOf(msg.get("MessageId"));
    String receipt = String.valueOf(msg.get("ReceiptHandle"));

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
    receiptHandles.put(receiptKey(id, attempts), new ReceiptEntry(receipt, nowMs + Math.max(1000L, retryAfter.toMillis())));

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
    if (failuresInMemory) {
      LOG.atWarn()
          .setMessage("failed SQS job is kept in memory only: set SqsQueueDriver.failedJobsIn")
          .addKeyValue("job", job.name())
          .addKeyValue("job_id", job.id())
          .log();
    }
    recordFailed(
        new FailedJob(
            UUID.randomUUID().toString(),
            driverName(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            FailedJob.formatException(error),
            clock.instant()));
    delete(job);
  }

  @Override
  public void recordFailed(FailedJob job) {
    failures.recordFailed(job);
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
    return failures.failedJobs();
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    return failures.findFailed(uuid);
  }

  @Override
  public boolean retryFailed(String uuid) {
    FailedJob found = failures.findFailed(uuid);
    if (found == null) {
      return false;
    }
    push(found.queue(), found.name(), found.payloadJson(), clock.instant(), null);
    return failures.forgetFailed(uuid);
  }

  @Override
  public boolean forgetFailed(String uuid) {
    return failures.forgetFailed(uuid);
  }

  @Override
  public long flushFailed() {
    return failures.flushFailed();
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
