package dev.tarva.ui.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.queue.MemoryQueueDriver;
import dev.tarva.queue.QueueManager;
import dev.tarva.queue.QueuedJob;
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.telemetry.SpanData;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.SpanStatus;
import dev.tarva.testing.TestClient;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class TarvaDashboardTest {

  @Test
  void enforcesAuthorizationAndRendersOverviewRoutesQueuesWithLiveRetryAndTraces() {
    Instant now = Instant.parse("2026-06-01T12:00:00Z");
    MemoryQueueDriver driver = new MemoryQueueDriver(InstantSource.fixed(now));
    driver.push("emails", "SendInvoice", "{}", now, null);
    QueuedJob popped = driver.pop("emails", java.time.Duration.ofSeconds(60));
    driver.fail(popped, new IllegalStateException("SMTP timeout"));
    String failedUuid = driver.failedJobs().getFirst().uuid();

    MemorySpanExporter traces = new MemorySpanExporter();
    traces.export(List.of(new SpanData(
        "4bf92f3577b34da6a3ce929d0e0e4736",
        "00f067aa0ba902b7",
        null,
        "GET /orders",
        SpanKind.SERVER,
        now,
        now.plusMillis(12),
        SpanStatus.OK,
        null,
        Map.of("http.status_code", 200))));

    TarvaDashboard dashboard = TarvaDashboard.builder()
        .authorize(req -> "secret-ops".equals(req.header("X-Ops-Key")))
        .probe("db", () -> {})
        .probe("smtp", () -> {
          throw new IllegalStateException("down");
        })
        .traces(traces)
        .plainHttpCookies()
        .build();

    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing",
            "QUEUE_CONNECTION", "memory")))
        .withServices(
            QueueManager.KEY,
            ctx -> QueueManager.builder()
                .driver("memory", boot -> driver)
                .defaultConnection("memory")
                .boot()
                .apply(ctx))
        .withRouting(r -> {
          r.get("/orders", req -> Response.text("orders")).name("orders.index");
          dashboard.routes(r);
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Default-deny authorization blocks unauthenticated visitors with 403
      client.get("/_tarva").assertStatus(403);

      // Overview renders health probes, heap stats, route/job/span counts
      var overview = client.withHeader("X-Ops-Key", "secret-ops").get("/_tarva");
      overview.assertOk()
          .assertSee("System Overview")
          .assertSee("healthy")
          .assertSee("degraded")
          .assertSee("kit.css?v=")
          .assertSee("datastar.js?v=");

      // Routes page lists compiled application routes
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_tarva/routes")
          .assertOk()
          .assertSee("/orders")
          .assertSee("orders.index");

      // Queues page lists the failed job, and Datastar POST retries it live
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_tarva/queues")
          .assertOk()
          .assertSee("SendInvoice")
          .assertSee(failedUuid);

      var retried = client
          .withHeader("X-Ops-Key", "secret-ops")
          .withHeader("Datastar-Request", "true")
          .post("/_tarva/queues/failed/" + failedUuid + "/retry", "");
      retried.assertOk()
          .assertSee("event: datastar-patch-elements")
          .assertSee("Job queued for retry")
          .assertSee("No failed jobs.");
      assertThat(driver.failedJobs()).isEmpty();
      assertThat(driver.size("emails")).isEqualTo(1);

      // Traces page lists recorded OpenTelemetry spans
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_tarva/traces")
          .assertOk()
          .assertSee("GET /orders")
          .assertSee("12 ms");
    }
  }
}
