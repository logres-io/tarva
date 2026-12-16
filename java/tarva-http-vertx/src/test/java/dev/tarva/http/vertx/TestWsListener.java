package dev.tarva.http.vertx;

import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

final class TestWsListener implements WebSocket.Listener {

  private final StringBuilder buffer = new StringBuilder();
  private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
  private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();

  @Override
  public @Nullable CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
    buffer.append(data);
    if (last) {
      messages.add(buffer.toString());
      buffer.setLength(0);
    }
    webSocket.request(1);
    return null;
  }

  @Override
  public @Nullable CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
    closeCode.complete(statusCode);
    return null;
  }

  String nextMessage() throws InterruptedException {
    String msg = messages.poll(5, TimeUnit.SECONDS);
    if (msg == null) {
      throw new AssertionError("Timed out waiting for WebSocket message");
    }
    return msg;
  }

  @Nullable String pollMessage(long timeoutMillis) throws InterruptedException {
    return messages.poll(timeoutMillis, TimeUnit.MILLISECONDS);
  }

  int awaitCloseCode() throws Exception {
    return closeCode.get(5, TimeUnit.SECONDS);
  }
}
