package dev.tarva.telemetry;

import java.util.List;

/// Sink that receives completed OpenTelemetry spans.
public interface SpanExporter {

  void export(List<SpanData> spans);

  default void shutdown() {}
}
