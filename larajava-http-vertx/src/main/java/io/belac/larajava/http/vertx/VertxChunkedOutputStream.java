package io.belac.larajava.http.vertx;

import io.vertx.core.Context;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpServerResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;

/// Blocking [OutputStream] written on a virtual thread that forwards chunks to a Vert.x
/// [HttpServerResponse] on its Netty event loop with backpressure.
final class VertxChunkedOutputStream extends OutputStream {

  private final HttpServerResponse response;
  private final Context loop;

  VertxChunkedOutputStream(HttpServerResponse response, Context loop) {
    this.response = response;
    this.loop = loop;
  }

  @Override
  public void write(int b) throws IOException {
    write(new byte[] {(byte) b}, 0, 1);
  }

  @Override
  public void write(byte[] b, int off, int len) throws IOException {
    if (len == 0) {
      return;
    }
    if (response.closed() || response.ended()) {
      throw new IOException("client closed response stream");
    }
    byte[] copy = Arrays.copyOfRange(b, off, off + len);
    Thread vt = Thread.currentThread();
    Throwable[] failure = new Throwable[1];
    boolean[] done = new boolean[1];
    loop.runOnContext(ignored -> {
      if (response.closed() || response.ended()) {
        failure[0] = new IOException("client closed response stream");
        done[0] = true;
        LockSupport.unpark(vt);
        return;
      }
      response.write(Buffer.buffer(copy)).onComplete(ar -> {
        if (ar.failed()) {
          failure[0] = ar.cause();
        }
        done[0] = true;
        LockSupport.unpark(vt);
      });
    });
    while (!done[0]) {
      LockSupport.park();
      if (Thread.interrupted()) {
        Thread.currentThread().interrupt();
        throw new IOException("interrupted while streaming response");
      }
    }
    if (failure[0] != null) {
      if (failure[0] instanceof IOException io) {
        throw io;
      }
      throw new IOException("streaming write failed", failure[0]);
    }
  }

  @Override
  public void flush() {
    // Each write dispatches immediately to Netty.
  }

  @Override
  public void close() {
    loop.runOnContext(ignored -> {
      if (!response.ended() && !response.closed()) {
        response.end();
      }
    });
  }
}
