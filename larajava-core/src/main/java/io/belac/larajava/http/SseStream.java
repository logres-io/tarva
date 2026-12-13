package io.belac.larajava.http;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/// Stream handle passed to [SseWriter] for sending Server-Sent Events and flushing immediately.
public final class SseStream {

  private final OutputStream out;

  SseStream(OutputStream out) {
    this.out = out;
  }

  /// Writes and flushes one [SseEvent].
  public void send(SseEvent event) throws IOException {
    out.write(event.format().getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  /// Writes and flushes a plain `data:` event.
  public void send(String data) throws IOException {
    send(SseEvent.data(data));
  }

  /// Writes and flushes a named event whose payload is serialized as JSON.
  public void send(String event, Object jsonPayload) throws IOException {
    send(SseEvent.json(event, jsonPayload));
  }

  /// Writes and flushes an SSE comment (`: <text>\n\n`), commonly used as a keep-alive heartbeat.
  public void comment(String text) throws IOException {
    String clean = text.replace("\r", "").replace("\n", " ");
    out.write((": " + clean + "\n\n").getBytes(StandardCharsets.UTF_8));
    out.flush();
  }
}
