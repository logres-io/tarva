package dev.seroni.server;

import dev.seroni.concurrent.Threads;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

/// What a server adapter hands each request to. Implemented by the application.
public interface RequestDispatcher {

  /// Handles one request. Never throws: every failure becomes an error response. Call it on a
  /// virtual thread from [#threads()].
  Response handle(Request request);

  /// The application's threads; adapters run requests on `threads().io()`.
  Threads threads();
}
