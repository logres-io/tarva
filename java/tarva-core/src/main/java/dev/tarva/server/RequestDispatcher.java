package dev.tarva.server;

import dev.tarva.concurrent.Threads;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import java.util.function.Consumer;

/// What a server adapter hands each request to. Implemented by the application.
public interface RequestDispatcher {

  /// Handles one request. Never throws: every failure becomes an error response. Call it on a
  /// virtual thread from [#threads()].
  Response handle(Request request);

  /// Handles one request and hands any post-response termination callback to `onTerminate` instead
  /// of running it inline, so an HTTP server can flush the response to the client first. When no
  /// terminable middleware ran on the request, `onTerminate` is not invoked.
  default Response handle(Request request, Consumer<Runnable> onTerminate) {
    return handle(request);
  }

  /// The application's threads; adapters run requests on `threads().io()`.
  Threads threads();
}
