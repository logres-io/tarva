package io.belac.larajava.http.vertx;

import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

final class TestWsListener implements WebSocket.Listener {

  private final StringBuilder buffer = new StringBuilder();
  private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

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

  String nextMessage() throws InterruptedException {
    String msg = messages.poll(5, TimeUnit.SECONDS);
    if (msg == null) {
      throw new AssertionError("Timed out waiting for WebSocket message");
    }
    return msg;
  }
}
