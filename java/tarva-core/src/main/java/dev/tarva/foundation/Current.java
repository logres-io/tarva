package dev.tarva.foundation;

import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.routing.UrlGenerator;
import dev.tarva.session.Session;
import org.jspecify.annotations.Nullable;

/// The application and request in scope, read from anywhere below a handler, command or task.
///
/// Held in `ScopedValue`s, not `ThreadLocal`s: nothing is stored per thread, and a binding
/// ends when its scope ends.
public final class Current {

  static final ScopedValue<Application> APP = ScopedValue.newInstance();
  static final ScopedValue<RequestScope> REQUEST = ScopedValue.newInstance();
  static final String FAILURE_ATTR = "tarva.failure";

  private Current() {}

  public static Application app() {
    if (!APP.isBound()) {
      throw new IllegalStateException(
          "no application in scope: this runs outside a request, command or task");
    }
    return APP.get();
  }

  /// Whether an application is in scope: true inside a request, command or task.
  public static boolean hasApp() {
    return APP.isBound();
  }

  public static boolean inRequest() {
    return REQUEST.isBound();
  }

  /// The request being served, with its route parameters once routed.
  public static Request request() {
    if (!REQUEST.isBound()) {
      throw new IllegalStateException("no request in scope");
    }
    return REQUEST.get().request();
  }

  /// The request id, or null outside a request.
  public static @Nullable String requestId() {
    return REQUEST.isBound() ? REQUEST.get().requestId() : null;
  }

  public static UrlGenerator urls() {
    return app().urls();
  }

  /// Whether a session is bound to the current request scope.
  public static boolean hasSession() {
    return Session.isBound();
  }

  /// Reads an attribute stored on the current request scope, or `null` when absent or outside a request.
  public static @Nullable Object requestAttribute(String key) {
    return REQUEST.isBound() ? REQUEST.get().attribute(key) : null;
  }

  /// Stores an attribute on the current request scope.
  public static void setRequestAttribute(String key, @Nullable Object value) {
    if (REQUEST.isBound()) {
      REQUEST.get().setAttribute(key, value);
    }
  }

  /// The current request's session; fails on routes without `StartSession`.
  public static Session session() {
    return Session.current();
  }

  /// Updates the scoped request reference when middleware transforms the request (for example
  /// decrypting cookies), keeping `Current.request()` in sync.
  public static void updateRequest(Request updated) {
    if (REQUEST.isBound()) {
      REQUEST.get().routed(updated);
    }
  }

  /// The exception that the request's error response was rendered from, or null when no layer
  /// has failed. Middleware reads it to tell an error response from one a handler returned.
  public static @Nullable Throwable failure() {
    return attribute(FAILURE_ATTR) instanceof Throwable error ? error : null;
  }

  /// Reads a request-scoped attribute (such as head metadata or shared view data), or null.
  public static @Nullable Object attribute(String key) {
    return REQUEST.isBound() ? REQUEST.get().attribute(key) : null;
  }

  /// Sets a request-scoped attribute on the active request; no-op outside a request.
  public static void setAttribute(String key, @Nullable Object value) {
    if (REQUEST.isBound()) {
      REQUEST.get().setAttribute(key, value);
    }
  }

  /// Records a terminable middleware that ran on the current request so its
  /// [Middleware#terminate(Request, Response)] hook runs after the response is produced/sent.
  /// No-op outside a request.
  public static void recordTerminable(Middleware middleware) {
    if (REQUEST.isBound()) {
      REQUEST.get().addTerminable(middleware);
    }
  }
}
