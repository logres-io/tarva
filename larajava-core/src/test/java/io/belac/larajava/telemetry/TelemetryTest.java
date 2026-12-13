package io.belac.larajava.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.context.Context;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.httpclient.FakeResponse;
import io.belac.larajava.httpclient.Http;
import io.belac.larajava.httpclient.HttpFake;
import io.belac.larajava.testing.TestClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class TelemetryTest {

  @Test
  void parsesAndValidatesW3cTraceparent() {
    String valid = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    TraceContext ctx = TraceContext.parseTraceparent(valid);
    assertThat(ctx).isNotNull();
    assertThat(ctx.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    assertThat(ctx.spanId()).isEqualTo("00f067aa0ba902b7");
    assertThat(ctx.sampled()).isTrue();
    assertThat(ctx.toTraceparent()).isEqualTo(valid);

    assertThat(TraceContext.parseTraceparent("00-00000000000000000000000000000000-00f067aa0ba902b7-01"))
        .isNull();
    assertThat(TraceContext.parseTraceparent("ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"))
        .isNull();
    assertThat(TraceContext.parseTraceparent("garbage")).isNull();
  }

  @Test
  void middlewarePropagatesTraceparentEnrichesContextAndInjectsOutboundHttp() {
    MemorySpanExporter exporter = new MemorySpanExporter();
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
    String incomingParentId = "00f067aa0ba902b7";

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .withServices(Tracer.KEY, ctx -> new Tracer("orders-api", ctx.clock(), exporter))
            .withMiddleware(m -> m.append(TracingMiddleware.INSTANCE))
            .withRouting(
                r ->
                    r.get(
                        "/orders",
                        req -> {
                          Tracer.KEY.get().inSpan("db.fetch", () -> {});
                          Http.get("https://inventory.test/stock");
                          return Response.text(String.valueOf(Context.get("trace_id")));
                        }))
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond("https://inventory.test/stock", FakeResponse.text("ok"));

      var res =
          TestClient.of(app)
              .withHeader("traceparent", "00-" + incomingTraceId + "-" + incomingParentId + "-01")
              .get("/orders");
      res.assertOk();
      assertThat(res.text()).isEqualTo(incomingTraceId);
      assertThat(res.header("traceparent")).startsWith("00-" + incomingTraceId + "-");

      // Outbound HTTP request automatically carried traceparent for the same trace!
      var recorded = http.recorded().getFirst().request();
      assertThat(recorded.headers().get("traceparent")).startsWith("00-" + incomingTraceId + "-");

      // Recorded both child internal span and parent server span
      List<SpanData> spans = exporter.spans();
      assertThat(spans).hasSize(2);
      SpanData child = spans.get(0);
      SpanData server = spans.get(1);
      assertThat(child.name()).isEqualTo("db.fetch");
      assertThat(child.traceId()).isEqualTo(incomingTraceId);
      assertThat(child.parentSpanId()).isEqualTo(server.spanId());
      assertThat(server.kind()).isEqualTo(SpanKind.SERVER);
      assertThat(server.parentSpanId()).isEqualTo(incomingParentId);
      assertThat(server.attributes()).containsEntry("http.response.status_code", 200);
    }
  }

  @Test
  void otlpHttpExporterSendsValidOtlpV1JsonPayload() {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "OTEL_SERVICE_NAME", "billing-svc",
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://collector.test:4318")))
            .withClock(clock)
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond("http://collector.test:4318/v1/traces", FakeResponse.json(Map.of()));
      app.run(() -> Tracer.KEY.get().inSpan("charge.card", () -> {}));

      assertThat(http.recorded()).hasSize(1);
      var req = http.recorded().getFirst().request();
      assertThat(req.url()).isEqualTo("http://collector.test:4318/v1/traces");
      String body = new String(req.body(), StandardCharsets.UTF_8);
      assertThat(body)
          .contains("\"resourceSpans\"")
          .contains("\"service.name\"")
          .contains("\"billing-svc\"")
          .contains("\"charge.card\"");
    }
  }
}
