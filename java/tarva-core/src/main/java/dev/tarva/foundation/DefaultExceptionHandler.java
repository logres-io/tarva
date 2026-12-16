package dev.tarva.foundation;

import dev.tarva.http.Header;
import dev.tarva.http.HttpException;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import dev.tarva.validation.ValidationException;
import dev.tarva.view.Views;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// The default error responses, in Laravel's shapes.
///
/// - JSON when the client wants JSON: `{"message": "Not Found"}`. With `APP_DEBUG` on, a server
///   failure shows its real message and adds `error` (the exception's class) and `trace`.
/// - An HTML page otherwise, showing the status and its reason phrase (`404 Not Found`); a 403
///   shows the error's message instead.
/// - A [ValidationException] answers 422 with `{"message": "...", "errors": {"field":
///   ["..."]}}`, or an HTML page listing the messages.
/// - An [HttpException] keeps its status, message and headers. Anything else is a 500 that says
///   `Server Error` unless debug is on, and is logged with its stack trace.
public final class DefaultExceptionHandler implements ExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(DefaultExceptionHandler.class);

  private final @Nullable ExceptionConfiguration config;

  public DefaultExceptionHandler() {
    this(null);
  }

  public DefaultExceptionHandler(@Nullable ExceptionConfiguration config) {
    this.config = config;
  }

  @Override
  public void report(Request request, Throwable error) {
    boolean ignored = config != null && config.isIgnored(error);
    if (ignored) {
      return;
    }
    if (config != null) {
      config.report(error);
    }
    if (!(error instanceof HttpException)) {
      LOG.atError()
          .setMessage("request failed")
          .addKeyValue("method", request.method())
          .addKeyValue("path", request.path())
          .addKeyValue("request_id", Current.requestId())
          .setCause(error)
          .log();
    }
  }

  @Override
  public Response render(Request request, Throwable error, boolean debug) {
    report(request, error);
    if (config != null) {
      Response custom = config.renderCustom(request, error);
      if (custom != null) {
        return custom;
      }
    }
    if (error instanceof ValidationException invalid && !request.wantsJson() && Session.isBound()) {
      Session session = Session.current();
      session.flashErrors(invalid.errorBag(), invalid.errors());
      session.flashInput(request);
      return Redirect.back("/");
    }
    int status;
    String message;
    if (error instanceof HttpException http) {
      status = http.status();
      message = http.getMessage() == null ? reason(status) : http.getMessage();
    } else {
      status = 500;
      message = "Server Error";
    }
    boolean fault = !(error instanceof HttpException);
    boolean showFault = debug && fault;
    if (showFault && error.getMessage() != null) {
      message = error.getMessage();
    }
    Response response;
    if (request.wantsJson()) {
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("message", message);
      if (error instanceof ValidationException invalid) {
        body.put("errors", invalid.errors().asMap());
      }
      if (showFault) {
        body.put("error", error.getClass().getName());
        body.put("trace", trace(error));
      }
      response = Response.json(status, body);
    } else if (config != null && config.errorViewFor(status) != null && !showFault) {
      String viewName = config.errorViewFor(status);
      response = Views.of(viewName, Map.of("status", status, "message", message)).withStatus(status);
    } else {
      String shown = status == 403 || status == 422 || showFault ? message : reason(status);
      StringBuilder html = new StringBuilder(256)
          .append("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
          .append(status).append(' ').append(escape(reason(status)))
          .append("</title></head><body><h1>").append(status).append("</h1><p>")
          .append(escape(shown)).append("</p>");
      if (error instanceof ValidationException invalid) {
        html.append("<ul>");
        invalid.errors().asMap().forEach((field, messages) -> {
          for (String m : messages) {
            html.append("<li>").append(escape(m)).append("</li>");
          }
        });
        html.append("</ul>");
      }
      if (showFault) {
        html.append("<pre>").append(escape(error.getClass().getName()));
        for (String frame : trace(error)) {
          html.append("\n  at ").append(escape(frame));
        }
        html.append("</pre>");
      }
      response = Response.html(html.append("</body></html>").toString()).withStatus(status);
    }
    response = response.withHeader("X-Content-Type-Options", "nosniff");
    if (error instanceof HttpException http) {
      for (Header h : http.headers()) {
        response = response.withHeader(h.name(), h.value());
      }
    }
    return response;
  }

  /// The first frames of a stack trace, as text.
  private static List<String> trace(Throwable error) {
    StackTraceElement[] frames = error.getStackTrace();
    int n = Math.min(frames.length, 30);
    List<String> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      out.add(frames[i].toString());
    }
    return out;
  }

  /// The reason phrase of a status, as error pages show it: `Not Found` for 404.
  public static String reason(int status) {
    return switch (status) {
      case 400 -> "Bad Request";
      case 401 -> "Unauthorized";
      case 403 -> "Forbidden";
      case 404 -> "Not Found";
      case 405 -> "Method Not Allowed";
      case 409 -> "Conflict";
      case 413 -> "Payload Too Large";
      case 419 -> "Page Expired";
      case 422 -> "Unprocessable Content";
      case 429 -> "Too Many Requests";
      case 503 -> "Service Unavailable";
      default -> status >= 500 ? "Server Error" : "Error";
    };
  }

  private static String escape(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '<' -> sb.append("&lt;");
        case '>' -> sb.append("&gt;");
        case '&' -> sb.append("&amp;");
        case '"' -> sb.append("&quot;");
        case '\'' -> sb.append("&#39;");
        default -> sb.append(c);
      }
    }
    return sb.toString();
  }
}
