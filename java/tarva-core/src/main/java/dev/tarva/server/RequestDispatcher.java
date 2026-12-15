package dev.tarva.server;

import dev.tarva.concurrent.Threads;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

/// What a server adapter hands each request to. Implemented by the application.
public interface RequestDispatcher {

  /// Handles one request. Never throws: every failure becomes an error response. Call it on a
  /// virtual thread from [#threads()].
  Response handle(Request request);

  /// The application's threads; adapters run requests on `threads().io()`.
  Threads threads();
}
