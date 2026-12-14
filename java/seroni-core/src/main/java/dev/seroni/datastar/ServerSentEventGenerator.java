package dev.seroni.datastar;

import dev.seroni.json.Json;
import dev.seroni.view.Html;
import dev.seroni.view.Views;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/// Writes Datastar 1.0 Server-Sent Events (`datastar-patch-elements`, `datastar-patch-signals`,
/// keep-alive pings, and CSP-safe UI actions) to an [OutputStream], flushing after each event.
public final class ServerSentEventGenerator {

  public static final long DEFAULT_RETRY_MILLIS = 1000L;

  private final OutputStream out;
  private volatile boolean closed;

  public ServerSentEventGenerator(OutputStream out) {
    this.out = out;
  }

  /// Patches elements with default options (`outer` morph by element `id`).
  public void patchElements(String html) {
    patchElements(html, PatchElementsOptions.defaults());
  }

  /// Patches an [Html] fragment rendered by `Views` or JTE.
  public void patchElements(Html html) {
    patchElements(html.value(), PatchElementsOptions.defaults());
  }

  /// Renders a registered view (e.g. a JTE fragment `"posts#row"`) and patches it into the page.
  public void patchView(String viewName, Map<String, @Nullable Object> data) {
    patchElements(Views.render(viewName, data));
  }

  /// Renders a registered view and patches it with explicit [PatchElementsOptions].
  public void patchView(
      String viewName, Map<String, @Nullable Object> data, PatchElementsOptions options) {
    patchElements(Views.render(viewName, data).value(), options);
  }

  /// Patches elements using explicit [PatchElementsOptions].
  public void patchElements(String html, PatchElementsOptions options) {
    boolean remove = options.mode() == ElementPatchMode.REMOVE;
    if (options.selector() != null && options.selector().isBlank()) {
      throw new IllegalArgumentException("selector must not be blank");
    }
    if (remove && options.selector() == null && html.isBlank()) {
      throw new IllegalArgumentException("removing needs a selector or the elements to remove");
    }
    if (!remove && html.isBlank()) {
      throw new IllegalArgumentException("elements must not be blank");
    }
    StringBuilder sb = begin("datastar-patch-elements", options.eventId(), options.retryMillis());
    String selector = options.selector();
    if (selector != null) {
      singleLine("selector", selector);
      sb.append("data: selector ").append(selector).append('\n');
    }
    if (options.mode() != ElementPatchMode.OUTER) {
      sb.append("data: mode ").append(options.mode().wire()).append('\n');
    }
    if (options.useViewTransition()) {
      sb.append("data: useViewTransition true\n");
    }
    if (options.namespace() != Namespace.HTML) {
      sb.append("data: namespace ").append(options.namespace().wire()).append('\n');
    }
    if (!html.isBlank()) {
      for (String line : html.split("\r\n|\r|\n", -1)) {
        sb.append("data: elements ").append(line).append('\n');
      }
    }
    send(sb);
  }

  /// Removes elements matching `selector`.
  public void remove(String selector) {
    patchElements(
        "", PatchElementsOptions.defaults().selector(selector).mode(ElementPatchMode.REMOVE));
  }

  /// Patches client signals with a JSON merge patch object (RFC 7386).
  public void patchSignals(String json) {
    patchSignals(json, PatchSignalsOptions.defaults());
  }

  /// Serializes `signals` to JSON (using Seroni's shared `Json` mapper) and patches client signals.
  public void patchSignals(Object signals) {
    patchSignals(Json.string(signals), PatchSignalsOptions.defaults());
  }

  /// Patches client signals with explicit [PatchSignalsOptions].
  public void patchSignals(String json, PatchSignalsOptions options) {
    try {
      Json.mapper().readTree(json);
    } catch (JacksonException e) {
      throw new IllegalArgumentException("signals must be valid JSON", e);
    }
    StringBuilder sb = begin("datastar-patch-signals", options.eventId(), options.retryMillis());
    if (options.onlyIfMissing()) {
      sb.append("data: onlyIfMissing true\n");
    }
    for (String line : json.split("\r\n|\r|\n", -1)) {
      sb.append("data: signals ").append(line).append('\n');
    }
    send(sb);
  }

  /// Navigates the browser to a local path via a self-removing `data-init` element (no inline
  /// `<script>` tag required). Refuses non-local URLs to prevent open redirects.
  public void redirect(String localPath) {
    requireLocalPath(localPath);
    String expr = "window.location.assign(" + Json.string(localPath) + "); el.remove()";
    appendHiddenInit(expr);
  }

  /// Updates the browser URL bar without navigation (`history.replaceState`) via a self-removing
  /// `data-init` element.
  public void replaceUrl(String localPath) {
    requireLocalPath(localPath);
    String expr = "history.replaceState({}, '', " + Json.string(localPath) + "); el.remove()";
    appendHiddenInit(expr);
  }

  /// Moves focus to element `id` once preceding patches apply.
  public void focus(String id) {
    String cleanId = requireSafeId(id);
    String expr =
        "requestAnimationFrame(() => document.getElementById('"
            + cleanId
            + "')?.focus()); el.remove()";
    appendHiddenInit(expr);
  }

  /// Closes the `<dialog>` element with `dialogId`.
  public void closeDialog(String dialogId) {
    String cleanId = requireSafeId(dialogId);
    String expr = "document.getElementById('" + cleanId + "')?.close(); el.remove()";
    appendHiddenInit(expr);
  }

  /// Writes an SSE keep-alive comment (`: ping\n\n`) and flushes so proxies keep idle streams open.
  public void ping() {
    if (closed) {
      throw new IllegalStateException("the stream is closed");
    }
    try {
      out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException e) {
      throw new ClientDisconnectedException(e);
    }
  }

  /// Marks this generator closed; later writes throw [IllegalStateException].
  public void close() {
    closed = true;
  }

  private void appendHiddenInit(String dataInitExpr) {
    String html = "<span hidden data-init=\"" + Html.escape(dataInitExpr) + "\"></span>";
    patchElements(
        html, PatchElementsOptions.defaults().selector("body").mode(ElementPatchMode.APPEND));
  }

  private static void requireLocalPath(String path) {
    if (!path.startsWith("/") || path.startsWith("//") || path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0) {
      throw new IllegalArgumentException("Datastar redirect/replaceUrl requires a local path starting with '/': " + path);
    }
  }

  private static String requireSafeId(String id) {
    if (id.isEmpty() || !id.matches("[A-Za-z0-9_:-]+")) {
      throw new IllegalArgumentException("invalid HTML element id: " + id);
    }
    return id;
  }

  private StringBuilder begin(String event, @Nullable String eventId, long retryMillis) {
    if (closed) {
      throw new IllegalStateException("the stream is closed");
    }
    StringBuilder sb = new StringBuilder(128).append("event: ").append(event).append('\n');
    if (eventId != null) {
      singleLine("eventId", eventId);
      sb.append("id: ").append(eventId).append('\n');
    }
    if (retryMillis < 0) {
      throw new IllegalArgumentException("retry must not be negative");
    }
    if (retryMillis != DEFAULT_RETRY_MILLIS) {
      sb.append("retry: ").append(retryMillis).append('\n');
    }
    return sb;
  }

  private static void singleLine(String what, String value) {
    if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
      throw new IllegalArgumentException(what + " must not contain a line break");
    }
  }

  private void send(StringBuilder event) {
    event.append('\n');
    try {
      out.write(event.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException e) {
      throw new ClientDisconnectedException(e);
    }
  }
}
