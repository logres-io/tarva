package io.belac.larajava.inertia;

import io.belac.larajava.config.Config;
import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import io.belac.larajava.json.Json;
import io.belac.larajava.vite.Vite;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/// Renders a page with Inertia's server-side rendering server, when `INERTIA_SSR` is on. A
/// server that is down, slow or fails leaves the page to the browser.
final class InertiaSsr {

  private static final Logger LOG = LoggerFactory.getLogger(InertiaSsr.class);

  /// How long a page waits for the server before it renders in the browser instead.
  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private final String url;

  private InertiaSsr(String url) {
    this.url = url;
  }

  /// The renderer the configuration asks for, or null when `INERTIA_SSR` is off.
  static @Nullable InertiaSsr from(Config config) {
    if (!config.bool("inertia.ssr", false)) {
      return null;
    }
    String base = config.string("inertia.ssr.url", "http://127.0.0.1:13714");
    while (base.endsWith("/")) {
      base = base.substring(0, base.length() - 1);
    }
    return new InertiaSsr(base);
  }

  @Nullable SsrPage render(String encodedPage) {
    // While Vite's development server runs, it renders the page itself.
    String hot = Vite.current().hotUrl();
    String target = hot == null ? url + "/render" : hot + "/__inertia_ssr";
    try {
      ClientResponse reply = Http.timeout(TIMEOUT)
          .body(encodedPage.getBytes(StandardCharsets.UTF_8), "application/json")
          .post(target);
      if (reply.status() != 200) {
        failed(target, "the server answered " + reply.status(), null);
        return null;
      }
      JsonNode rendered = Json.tree(reply.body());
      // Vite's development server answers null while it warms up.
      if (rendered == null || rendered.isNull() || !rendered.isObject()) {
        return null;
      }
      List<String> head = new ArrayList<>();
      for (JsonNode element : rendered.path("head")) {
        head.add(element.asString(""));
      }
      return new SsrPage(head, rendered.path("body").asString(""));
    } catch (RuntimeException e) {
      failed(target, "the request failed", e);
      return null;
    }
  }

  /// One line per failed page, without a stack trace: while the renderer is down every page
  /// fails the same way, and the trace would bury the rest of the log.
  private static void failed(String target, String why, @Nullable Throwable cause) {
    LOG.atWarn()
        .setMessage("server-side rendering failed, so the page renders in the browser")
        .addKeyValue("url", target)
        .addKeyValue("reason", why)
        .addKeyValue("error", cause == null ? "" : cause.getClass().getSimpleName())
        .log();
  }
}
