package dev.seroni.datastar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.http.Headers;
import dev.seroni.http.HttpException;
import dev.seroni.http.Method;
import dev.seroni.http.Request;
import dev.seroni.testing.TestClient;
import dev.seroni.validation.ValidationException;
import dev.seroni.view.ViewRegistry;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class DatastarTest {

  @Test
  void readsSignalsFromQueryOnGetAndBodyOnPostAndEnforcesLimits() {
    Request getReq = Request.of(
        Method.GET,
        "/search?datastar=%7B%22q%22%3A%22seroni%22%2C%22page%22%3A2%7D",
        Headers.of("Datastar-Request", "true"),
        new byte[0],
        "127.0.0.1");
    assertThat(Datastar.isDatastarRequest(getReq)).isTrue();
    SearchSignals fromGet = Datastar.signals(getReq, SearchSignals.class);
    assertThat(fromGet).isEqualTo(new SearchSignals("seroni", 2));

    Request postReq = Request.of(
        Method.POST,
        "/search",
        Headers.of("Content-Type", "application/json"),
        "{\"q\":\"java27\",\"page\":3}".getBytes(StandardCharsets.UTF_8),
        "127.0.0.1");
    assertThat(Datastar.isDatastarRequest(postReq)).isFalse();
    assertThat(Datastar.signals(postReq, SearchSignals.class))
        .isEqualTo(new SearchSignals("java27", 3));

    // Oversized body (> 1 MiB) -> 413 Payload Too Large
    Request huge = Request.of(
        Method.POST, "/search", Headers.empty(), new byte[Datastar.MAX_SIGNAL_BYTES + 1], "127.0.0.1");
    assertThatThrownBy(() -> Datastar.signals(huge))
        .isInstanceOf(HttpException.class)
        .extracting(e -> ((HttpException) e).status())
        .isEqualTo(413);

    // Invalid JSON -> 422 ValidationException
    Request invalid = Request.of(
        Method.POST, "/search", Headers.empty(), "{bad-json".getBytes(StandardCharsets.UTF_8), "127.0.0.1");
    assertThatThrownBy(() -> Datastar.signals(invalid)).isInstanceOf(ValidationException.class);
  }

  @Test
  void sseGeneratorEmitsDatastar10WireFormatAndCspSafeActions() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ServerSentEventGenerator sse = new ServerSentEventGenerator(out);

    sse.patchElements("<div id=\"banner\">\n  Hello\n</div>");
    sse.patchElements(
        "<li id=\"item-2\">Two</li>",
        PatchElementsOptions.defaults()
            .selector("#items")
            .mode(ElementPatchMode.APPEND)
            .useViewTransition(true)
            .namespace(Namespace.SVG)
            .eventId("evt-1")
            .retry(2500));
    sse.remove("#stale");
    sse.patchSignals("{\"count\":5}", PatchSignalsOptions.defaults().onlyIfMissing(true));
    sse.redirect("/dashboard?tab=live");
    sse.replaceUrl("/items/42");
    sse.focus("search-box");
    sse.closeDialog("confirm-modal");
    sse.ping();
    sse.close();

    String wire = out.toString(StandardCharsets.UTF_8);
    assertThat(wire)
        .contains("event: datastar-patch-elements\ndata: elements <div id=\"banner\">\ndata: elements   Hello\ndata: elements </div>\n\n")
        .contains("event: datastar-patch-elements\nid: evt-1\nretry: 2500\ndata: selector #items\ndata: mode append\ndata: useViewTransition true\ndata: namespace svg\ndata: elements <li id=\"item-2\">Two</li>\n\n")
        .contains("event: datastar-patch-elements\ndata: selector #stale\ndata: mode remove\n\n")
        .contains("event: datastar-patch-signals\ndata: onlyIfMissing true\ndata: signals {\"count\":5}\n\n")
        .contains("window.location.assign(&quot;/dashboard?tab=live&quot;); el.remove()")
        .contains("history.replaceState({}, &#39;&#39;, &quot;/items/42&quot;); el.remove()")
        .contains("document.getElementById(&#39;search-box&#39;)?.focus()")
        .contains("document.getElementById(&#39;confirm-modal&#39;)?.close()")
        .contains(": ping\n\n");

    // Open redirect rejected
    ByteArrayOutputStream out2 = new ByteArrayOutputStream();
    ServerSentEventGenerator sse2 = new ServerSentEventGenerator(out2);
    assertThatThrownBy(() -> sse2.redirect("https://evil.example"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> sse2.redirect("//evil.example/path"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> sse2.focus("bad'id"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void datastarAssetsVerifiesPinnedSha256ServesImmutable304AndStreamsViewFragment() throws Exception {
    DatastarAssets assets = DatastarAssets.bundled()
        .withFile("app.css", "body { color: #111; }".getBytes(StandardCharsets.UTF_8));

    assertThat(assets.url("datastar.js")).startsWith("/seroni-ui/datastar.js?v=7380e0344b7f");
    assertThat(assets.scriptTag()).contains("<script type=\"module\" src=\"/seroni-ui/datastar.js?v=");

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withServices(ViewRegistry.KEY, ctx -> ViewRegistry.of(new StubViewEngine()))
        .withRouting(r -> {
          assets.routes(r);
          r.get("/stream", req -> Datastar.stream(req, sse -> {
            sse.patchView("row", Map.of("id", 9));
            sse.patchSignals(Map.of("loaded", true));
          }));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Serves vendored datastar.js matching pinned SHA-256
      var js = client.get("/seroni-ui/datastar.js");
      js.assertOk();
      assertThat(js.header("Cache-Control")).contains("immutable");
      String etag = js.header("ETag");
      assertThat(etag).isNotBlank();
      String actualSha = HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(js.response().bodyBytes()));
      assertThat(actualSha).isEqualTo(DatastarAssets.DATASTAR_SHA256);

      // Conditional 304 Not Modified
      client.withHeader("If-None-Match", etag).get("/seroni-ui/datastar.js").assertStatus(304);

      // Custom app asset + 404 on unknown
      client.get("/seroni-ui/app.css").assertOk().assertSee("color: #111");
      client.get("/seroni-ui/missing.js").assertStatus(404);

      // SSE stream endpoint
      var sseResp = client.get("/stream");
      sseResp.assertOk();
      assertThat(sseResp.header("Content-Type")).contains("text/event-stream");
      assertThat(sseResp.text())
          .contains("event: datastar-patch-elements")
          .contains("<tr id=\"row-9\">ok</tr>")
          .contains("event: datastar-patch-signals")
          .contains("\"loaded\":true");
    }
  }
}
