package dev.seroni.ui.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.queue.MemoryQueueDriver;
import dev.seroni.queue.QueueManager;
import dev.seroni.queue.QueuedJob;
import dev.seroni.telemetry.MemorySpanExporter;
import dev.seroni.telemetry.SpanData;
import dev.seroni.telemetry.SpanKind;
import dev.seroni.telemetry.SpanStatus;
import dev.seroni.testing.TestClient;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class SeroniDashboardTest {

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

    SeroniDashboard dashboard = SeroniDashboard.builder()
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
      client.get("/_seroni").assertStatus(403);

      // Overview renders health probes, heap stats, route/job/span counts
      var overview = client.withHeader("X-Ops-Key", "secret-ops").get("/_seroni");
      overview.assertOk()
          .assertSee("System Overview")
          .assertSee("healthy")
          .assertSee("degraded")
          .assertSee("kit.css?v=")
          .assertSee("datastar.js?v=");

      // Routes page lists compiled application routes
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_seroni/routes")
          .assertOk()
          .assertSee("/orders")
          .assertSee("orders.index");

      // Queues page lists the failed job, and Datastar POST retries it live
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_seroni/queues")
          .assertOk()
          .assertSee("SendInvoice")
          .assertSee(failedUuid);

      var retried = client
          .withHeader("X-Ops-Key", "secret-ops")
          .withHeader("Datastar-Request", "true")
          .post("/_seroni/queues/failed/" + failedUuid + "/retry", "");
      retried.assertOk()
          .assertSee("event: datastar-patch-elements")
          .assertSee("Job queued for retry")
          .assertSee("No failed jobs.");
      assertThat(driver.failedJobs()).isEmpty();
      assertThat(driver.size("emails")).isEqualTo(1);

      // Traces page lists recorded OpenTelemetry spans
      client.withHeader("X-Ops-Key", "secret-ops")
          .get("/_seroni/traces")
          .assertOk()
          .assertSee("GET /orders")
          .assertSee("12 ms");
    }
  }
}
