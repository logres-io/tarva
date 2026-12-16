package dev.tarva.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.httpclient.FakeResponse;
import dev.tarva.httpclient.Http;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.testing.TestClient;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class TelemetryEdgeCasesTest {

  @Test
  void rejectsMalformedTraceparentValuesAndStartsFreshRootSpanInMiddleware() {
    assertThat(TraceContext.parseTraceparent(null)).isNull();
    assertThat(TraceContext.parseTraceparent("")).isNull();
    assertThat(TraceContext.parseTraceparent("00-short-span-01")).isNull();
    // Missing hyphens
    assertThat(TraceContext.parseTraceparent(
            "00_4bf92f3577b34da6a3ce929d0e0e4736_00f067aa0ba902b7_01"))
        .isNull();
    // Uppercase hex rejected by W3C Trace Context spec
    assertThat(TraceContext.parseTraceparent(
            "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01"))
        .isNull();
    // All-zero trace ID or span ID rejected
    assertThat(TraceContext.parseTraceparent(
            "00-00000000000000000000000000000000-00f067aa0ba902b7-01"))
        .isNull();
    assertThat(TraceContext.parseTraceparent(
            "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01"))
        .isNull();
    // Version ff rejected
    assertThat(TraceContext.parseTraceparent(
            "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"))
        .isNull();
    // Invalid non-hex characters in flags
    assertThat(TraceContext.parseTraceparent(
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-zz"))
        .isNull();

    // Middleware gracefully ignores malformed incoming traceparent and starts a fresh valid root trace
    MemorySpanExporter exporter = new MemorySpanExporter();
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .withServices(Tracer.KEY, ctx -> new Tracer("api", ctx.clock(), exporter))
            .withMiddleware(m -> m.append(TracingMiddleware.INSTANCE))
            .withRouting(r -> r.get("/ping", req -> Response.text("pong")))
            .build()) {
      var res = TestClient.of(app).withHeader("traceparent", "not-a-valid-header").get("/ping");
      res.assertOk();
      TraceContext out = TraceContext.parseTraceparent(res.header("traceparent"));
      assertThat(out).isNotNull();
      assertThat(out.sampled()).isTrue();
      assertThat(exporter.spans()).hasSize(1);
      assertThat(exporter.spans().getFirst().parentSpanId()).isNull();
    }
  }

  @Test
  void preservesUnsampled00FlagAcrossChildSpansAndOutboundHttp() {
    String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
    String incomingSpanId = "00f067aa0ba902b7";
    String unsampledHeader = "00-" + incomingTraceId + "-" + incomingSpanId + "-00";

    TraceContext parsed = TraceContext.parseTraceparent(unsampledHeader);
    assertThat(parsed).isNotNull();
    assertThat(parsed.sampled()).isFalse();
    assertThat(parsed.traceFlags()).isEqualTo((byte) 0x00);
    assertThat(parsed.toTraceparent()).isEqualTo(unsampledHeader);

    TraceContext child = parsed.createChild();
    assertThat(child.traceId()).isEqualTo(incomingTraceId);
    assertThat(child.spanId()).isNotEqualTo(incomingSpanId);
    assertThat(child.sampled()).isFalse();
    assertThat(child.toTraceparent()).endsWith("-00");

    MemorySpanExporter exporter = new MemorySpanExporter();
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .withServices(Tracer.KEY, ctx -> new Tracer("api", ctx.clock(), exporter))
            .withMiddleware(m -> m.append(TracingMiddleware.INSTANCE))
            .withRouting(r -> r.get("/work", req -> {
              Http.get("https://downstream.test/check");
              return Response.text("ok");
            }))
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond("https://downstream.test/check", FakeResponse.text("ok"));

      var res = TestClient.of(app).withHeader("traceparent", unsampledHeader).get("/work");
      res.assertOk();
      assertThat(res.header("traceparent"))
          .startsWith("00-" + incomingTraceId + "-")
          .endsWith("-00");

      String outboundHeader = http.recorded().getFirst().request().headers().get("traceparent");
      assertThat(outboundHeader)
          .startsWith("00-" + incomingTraceId + "-")
          .endsWith("-00");
    }
  }

  @Test
  void otlpExporterHandlesHttp5xxAndTransportExceptionsWithoutCrashingCaller() {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T12:00:00Z"));
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "OTEL_SERVICE_NAME", "orders-svc",
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://collector.test:4318")))
            .withClock(clock)
            .withMiddleware(m -> m.append(TracingMiddleware.INSTANCE))
            .withRouting(r -> r.get("/checkout", req -> Response.text("paid")))
            .build()) {
      HttpFake http = HttpFake.on(app);
      AtomicInteger callCount = new AtomicInteger();
      http.respond(
          "http://collector.test:4318/v1/traces",
          HttpFake.callback(req -> {
            if (callCount.incrementAndGet() == 1) {
              return FakeResponse.status(503);
            }
            throw new IllegalStateException("connection refused");
          }));

      // 1. Collector returning HTTP 503 does not fail the HTTP request
      TestClient.of(app).get("/checkout").assertOk().assertSee("paid");
      assertThat(callCount.get()).isEqualTo(1);
      assertThat(http.recorded()).hasSize(1);

      // 2. Collector transport exception does not fail the HTTP request
      TestClient.of(app).get("/checkout").assertOk().assertSee("paid");
      assertThat(callCount.get()).isEqualTo(2);

      // 3. Empty span batch sends no HTTP request
      app.run(() -> Tracer.KEY.get().exporter().export(List.of()));
      assertThat(callCount.get()).isEqualTo(2);
    }
  }
}
