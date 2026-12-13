package dev.seroni.datastar;

import dev.seroni.foundation.Application;
import dev.seroni.foundation.Current;
import dev.seroni.http.HttpException;
import dev.seroni.http.Method;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.json.Json;
import dev.seroni.validation.ValidationException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/// Datastar 1.0 server adapter: detects Datastar requests, reads client signals (query param for
/// `GET`/`HEAD`/`DELETE`, JSON body up to 1 MiB for other methods), and streams SSE patch events.
///
/// ```java
/// router.get("/clock", request -> Datastar.stream(request, sse -> {
///   sse.patchElements("<div id=\"clock\">" + clock.instant() + "</div>");
/// }));
/// ```
public final class Datastar {

  public static final int MAX_SIGNAL_BYTES = 1 << 20;
  public static final String REQUEST_HEADER = "Datastar-Request";

  private Datastar() {}

  /// Returns whether `request` was initiated by Datastar (`Datastar-Request: true`).
  public static boolean isDatastarRequest(Request request) {
    return "true".equalsIgnoreCase(request.header(REQUEST_HEADER));
  }

  /// Reads the client's signals as a JSON tree (`datastar` query param for `GET`/`HEAD`/`DELETE`,
  /// JSON body for other methods; rejects payloads > 1 MiB with `413 Payload Too Large`).
  public static JsonNode signals(Request request) {
    boolean inQuery = signalsInQuery(request.method());
    String field = inQuery ? "datastar" : "body";
    JsonNode node;
    try {
      if (inQuery) {
        String raw = request.query("datastar");
        if (raw == null || raw.isBlank()) {
          throw ValidationException.withMessages(
              Map.of(field, "The datastar query parameter is required."));
        }
        node = Json.mapper().readTree(raw);
      } else {
        byte[] body = request.body();
        if (body.length > MAX_SIGNAL_BYTES) {
          throw new HttpException(413, "Payload Too Large");
        }
        node = Json.mapper().readTree(body);
      }
    } catch (JacksonException e) {
      throw ValidationException.withMessages(Map.of(field, "Signals are not valid JSON."));
    }
    if (node == null || node.isMissingNode() || node.isNull()) {
      throw ValidationException.withMessages(Map.of(field, "Signals are required."));
    }
    return node;
  }

  /// Decodes the client's signals into a typed record or POJO.
  public static <T> T signals(Request request, Class<T> type) {
    JsonNode node = signals(request);
    try {
      return Json.mapper().treeToValue(node, type);
    } catch (JacksonException e) {
      throw ValidationException.withMessages(
          Map.of("signals", "Signals do not match the expected shape."));
    }
  }

  /// Starts a `text/event-stream` Datastar response streamed over virtual threads, re-binding the
  /// application service scope (`Views`, `DB`, `Cache`, etc.) if one was active when the handler ran.
  public static Response stream(Request request, DatastarStream events) {
    Application app = Current.hasApp() ? Current.app() : null;
    return Response.stream(
            "text/event-stream; charset=utf-8",
            out -> {
              if (app != null && !Current.hasApp()) {
                try {
                  app.call(() -> {
                    runStream(out, events);
                    return null;
                  });
                } catch (IOException e) {
                  throw e;
                } catch (RuntimeException e) {
                  throw e;
                } catch (Exception e) {
                  throw new IOException("Datastar stream failed", e);
                }
              } else {
                runStream(out, events);
              }
            })
        .withHeader("Cache-Control", "no-cache")
        .withHeader("Connection", "keep-alive")
        .withHeader("X-Accel-Buffering", "no");
  }

  private static void runStream(OutputStream out, DatastarStream events) throws IOException {
    ServerSentEventGenerator sse = new ServerSentEventGenerator(out);
    try {
      events.run(sse);
    } catch (IOException e) {
      throw e;
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IOException("Datastar stream failed", e);
    } finally {
      sse.close();
    }
  }

  private static boolean signalsInQuery(Method method) {
    return method == Method.GET || method == Method.HEAD || method == Method.DELETE;
  }
}
