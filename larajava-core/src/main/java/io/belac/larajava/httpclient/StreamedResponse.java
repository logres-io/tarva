package io.belac.larajava.httpclient;

import io.belac.larajava.http.Headers;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// An open streamed HTTP response returned by `PendingRequest.stream(...)`. Close when finished.
public final class StreamedResponse implements AutoCloseable {

  private final int status;
  private final Headers headers;
  private final InputStream body;
  private final String url;

  public StreamedResponse(int status, Headers headers, InputStream body, String url) {
    this.status = status;
    this.headers = headers;
    this.body = body;
    this.url = url;
  }

  public int status() {
    return status;
  }

  public boolean successful() {
    return status >= 200 && status < 300;
  }

  public Headers headers() {
    return headers;
  }

  public @Nullable String header(String name) {
    return headers.first(name);
  }

  public InputStream body() {
    return body;
  }

  public String url() {
    return url;
  }

  /// Streams Server-Sent Events from [#body()] into `consumer`.
  public void forEachEvent(Consumer<SseEvent> consumer) {
    SseReader.forEach(body, consumer);
  }

  /// Reads all Server-Sent Events from [#body()].
  public List<SseEvent> events() {
    return SseReader.readAll(body);
  }

  @Override
  public void close() {
    try {
      body.close();
    } catch (IOException e) {
      throw new UncheckedIOException("failed to close HTTP response stream", e);
    }
  }
}
