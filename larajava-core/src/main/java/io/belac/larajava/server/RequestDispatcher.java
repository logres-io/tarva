package io.belac.larajava.server;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// What a server adapter hands each request to. Implemented by the application.
public interface RequestDispatcher {

  /// Handles one request. Never throws: every failure becomes an error response. Call it on a
  /// virtual thread from [#threads()].
  Response handle(Request request);

  /// The application's threads; adapters run requests on `threads().io()`.
  Threads threads();
}
