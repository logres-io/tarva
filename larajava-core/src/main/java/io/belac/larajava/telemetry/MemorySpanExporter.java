package io.belac.larajava.telemetry;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/// In-memory [SpanExporter] for asserting recorded spans in tests.
public final class MemorySpanExporter implements SpanExporter {

  private final CopyOnWriteArrayList<SpanData> spans = new CopyOnWriteArrayList<>();

  @Override
  public void export(List<SpanData> batch) {
    spans.addAll(batch);
  }

  public List<SpanData> spans() {
    return List.copyOf(spans);
  }

  public void clear() {
    spans.clear();
  }
}
