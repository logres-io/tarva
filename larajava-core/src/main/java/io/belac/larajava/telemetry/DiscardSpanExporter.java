package io.belac.larajava.telemetry;

import java.util.List;

/// No-op [SpanExporter] used when tracing export is disabled (`OTEL_TRACES_EXPORTER=none`).
public final class DiscardSpanExporter implements SpanExporter {

  public static final DiscardSpanExporter INSTANCE = new DiscardSpanExporter();

  private DiscardSpanExporter() {}

  @Override
  public void export(List<SpanData> spans) {}
}
