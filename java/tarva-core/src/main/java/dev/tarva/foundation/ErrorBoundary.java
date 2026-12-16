package dev.tarva.foundation;

import dev.tarva.http.Handler;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Wraps each middleware layer so an exception becomes a response at the layer that threw it.
/// Middleware outside that layer then sees a response, not an exception, as in Laravel: a global
/// middleware adds its headers to a 404 as well as to a 200.
final class ErrorBoundary implements UnaryOperator<Handler> {

  private static final Logger LOG = LoggerFactory.getLogger(ErrorBoundary.class);

  private final ExceptionHandler exceptions;
  private final boolean debug;

  ErrorBoundary(ExceptionHandler exceptions, boolean debug) {
    this.exceptions = exceptions;
    this.debug = debug;
  }

  @Override
  public Handler apply(Handler inner) {
    return request -> {
      try {
        return inner.handle(request);
      } catch (Exception | StackOverflowError e) {
        if (Application.PROPAGATE_EXCEPTIONS.isBound()
            && Boolean.TRUE.equals(Application.PROPAGATE_EXCEPTIONS.get())) {
          if (e instanceof RuntimeException re) {
            throw re;
          }
          if (e instanceof Error err) {
            throw err;
          }
          throw new RuntimeException(e);
        }
        return render(request, e);
      }
    };
  }

  Response render(Request request, Throwable error) {
    Current.setAttribute(Current.FAILURE_ATTR, error);
    try {
      return exceptions.render(request, error, debug);
    } catch (RuntimeException e) {
      LOG.atError().setMessage("the exception handler failed").setCause(e).log();
      return Response.status(500);
    }
  }

  void report(Request request, Throwable error) {
    try {
      exceptions.report(request, error);
    } catch (RuntimeException e) {
      LOG.atError().setMessage("the exception reporter failed").setCause(e).log();
    }
  }
}
