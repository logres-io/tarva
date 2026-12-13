package io.belac.larajava.telemetry;

/// OpenTelemetry span kind (maps to OTLP integer codes 1..5).
public enum SpanKind {
  INTERNAL(1),
  SERVER(2),
  CLIENT(3),
  PRODUCER(4),
  CONSUMER(5);

  private final int otlpCode;

  SpanKind(int otlpCode) {
    this.otlpCode = otlpCode;
  }

  public int otlpCode() {
    return otlpCode;
  }
}
