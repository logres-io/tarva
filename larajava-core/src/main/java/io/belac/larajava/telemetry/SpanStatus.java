package io.belac.larajava.telemetry;

/// OpenTelemetry span status code (maps to OTLP integer codes 0..2).
public enum SpanStatus {
  UNSET(0),
  OK(1),
  ERROR(2);

  private final int otlpCode;

  SpanStatus(int otlpCode) {
    this.otlpCode = otlpCode;
  }

  public int otlpCode() {
    return otlpCode;
  }
}
