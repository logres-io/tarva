package dev.seroni.datastar;

import java.io.IOException;

/// Thrown by [ServerSentEventGenerator] when writing an SSE event fails because the client closed
/// the connection.
public final class ClientDisconnectedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ClientDisconnectedException(IOException cause) {
    super("SSE client disconnected", cause);
  }
}
