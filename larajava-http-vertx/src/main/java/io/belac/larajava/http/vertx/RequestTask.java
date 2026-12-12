package io.belac.larajava.http.vertx;

import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.vertx.core.Context;
import io.vertx.core.Handler;
import io.vertx.core.http.HttpServerRequest;
import org.jspecify.annotations.Nullable;

/// One request's trip across threads, as a single object: it is the task the virtual thread
/// runs, and then the task the event loop runs to write the response. One allocation instead of
/// a closure per hop.
final class RequestTask implements Runnable, Handler<Void> {

  private final VertxHttpServer server;
  private final HttpServerRequest raw;
  private final Request request;
  private final Context loop;
  // Written on the virtual thread, read on the event loop after runOnContext hands over.
  private @Nullable Response response;

  RequestTask(VertxHttpServer server, HttpServerRequest raw, Request request, Context loop) {
    this.server = server;
    this.raw = raw;
    this.request = request;
    this.loop = loop;
  }

  /// On the request's virtual thread: run the application, then hand back to the event loop.
  /// The thread ends here; it does not wait for the write.
  @Override
  public void run() {
    response = server.handle(request);
    loop.runOnContext(this);
  }

  /// On the event loop: write the response.
  @Override
  public void handle(Void ignored) {
    server.write(raw, response);
  }
}
