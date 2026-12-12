package io.belac.larajava.inertia;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.head.Head;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import io.belac.larajava.view.ViewRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InertiaSsrTest {

  private static Application app(Map<String, String> env) {
    return Application.configure(Env.of(env))
        .withServices(ViewRegistry.KEY, ctx -> ViewRegistry.of(new InertiaTestViews()))
        .withMiddleware(m -> m.alias("inertia", InertiaMiddleware.builder().version("v1").build()))
        .withRouting(r -> r.middleware("inertia").group(web -> {
          web.get("/posts/1", request -> {
            Head.setTitle("Hello");
            return Inertia.render("Posts/Show", "title", "Hello <world>");
          });
          web.get("/map", request -> {
            Inertia.withoutSsr();
            return Inertia.render("Map");
          });
        }))
        .build();
  }

  /// A server that answers as Inertia's SSR server does, recording what it was sent.
  private static HttpServer ssrServer(String path, int status, String reply, List<String> received)
      throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(path, exchange -> {
      received.add(exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Content-Type")
          + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      byte[] body = reply.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(status, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
    server.start();
    return server;
  }

  private static final String RENDERED = """
      {"head": ["<title data-inertia=\\"title\\">From the client</title>",
                "<meta name=\\"theme-color\\" content=\\"#fff\\" data-inertia=\\"theme\\">",
                "<link rel=\\"icon\\" href=\\"/favicon.ico\\">"],
       "body": "<div id=\\"app\\" data-server-rendered=\\"true\\"><h1>Hello</h1></div>"}
      """;

  @Test
  void rendersThePageWithTheSsrServerAndKeepsItsOwnHeadTags(@TempDir Path dir) throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    HttpServer server = ssrServer("/render", 200, RENDERED, received);
    try (Application app = app(Map.of(
        "APP_ENV", "testing",
        "APP_NAME", "Acme",
        "APP_PUBLIC_DIR", dir.toString(),
        "INERTIA_SSR", "true",
        "INERTIA_SSR_URL", "http://127.0.0.1:" + server.getAddress().getPort() + "/"))) {
      TestClient http = TestClient.of(app);

      String page = http.get("/posts/1").assertOk().text();
      // The body is the server's markup; of its head, only what the page's own head lacks.
      assertThat(page).isEqualTo("<!DOCTYPE html><html data-view=\"app\" data-theme=\"null\""
          + " data-ssr=\"true\" data-component=\"Posts/Show\"><head>\n"
          + "<title data-inertia=\"title\">Hello \u00b7 Acme</title>\n"
          + "<meta name=\"theme-color\" content=\"#fff\" data-inertia=\"theme\">\n"
          + "<link rel=\"icon\" href=\"/favicon.ico\">\n"
          + "</head><body><div id=\"app\" data-server-rendered=\"true\"><h1>Hello</h1></div>"
          + "</body></html>");
      assertThat(received).hasSize(1);
      assertThat(received.get(0))
          .startsWith("POST application/json {\"component\":\"Posts/Show\",\"props\":{")
          .contains("\"title\":\"Hello \\u003cworld\\u003e\"")
          .endsWith("\"url\":\"/posts/1\",\"version\":\"v1\",\"sharedProps\":[\"errors\",\"head\"]}");

      // A page that opts out, and a visit by the client, never reach the SSR server.
      assertThat(http.get("/map").text()).contains("data-ssr=\"false\"").contains("<div id=\"app\"></div>");
      http.asInertia("v1").get("/posts/1").assertInertia("Posts/Show");
      assertThat(received).hasSize(1);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void whileViteRunsItsDevelopmentServerRendersThePage(@TempDir Path dir) throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    HttpServer vite = ssrServer("/__inertia_ssr", 200, RENDERED, received);
    Files.writeString(dir.resolve("hot"), "http://127.0.0.1:" + vite.getAddress().getPort());
    try (Application app = app(Map.of(
        "APP_ENV", "testing",
        "APP_DEBUG", "true",
        "APP_PUBLIC_DIR", dir.toString(),
        "INERTIA_SSR", "true",
        "INERTIA_SSR_URL", "http://127.0.0.1:1"))) {
      assertThat(TestClient.of(app).get("/posts/1").text()).contains("data-server-rendered=\"true\"");
      assertThat(received).hasSize(1);
    } finally {
      vite.stop(0);
    }
  }

  @Test
  void aServerThatIsDownFailsOrIsWarmingUpLeavesThePageToTheBrowser(@TempDir Path dir)
      throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    HttpServer failing = ssrServer("/render", 500, "{\"error\":\"window is not defined\"}", received);
    HttpServer warming = ssrServer("/render", 200, "null", received);
    HttpServer garbage = ssrServer("/render", 200, "<html>", received);
    try {
      for (String url : List.of(
          "http://127.0.0.1:" + failing.getAddress().getPort(),
          "http://127.0.0.1:" + warming.getAddress().getPort(),
          "http://127.0.0.1:" + garbage.getAddress().getPort(),
          "http://127.0.0.1:1")) {
        try (Application app = app(Map.of(
            "APP_ENV", "testing",
            "APP_PUBLIC_DIR", dir.toString(),
            "INERTIA_SSR", "true",
            "INERTIA_SSR_URL", url))) {
          TestResponse page = TestClient.of(app).get("/posts/1").assertOk();
          assertThat(page.text()).as(url)
              .contains("data-ssr=\"false\"")
              .contains("<script data-page=\"app\" type=\"application/json\">")
              .endsWith("</script><div id=\"app\"></div></body></html>");
          page.assertInertia("Posts/Show").assertProp("title", "Hello <world>");
        }
      }
      assertThat(received).hasSize(3);
    } finally {
      failing.stop(0);
      warming.stop(0);
      garbage.stop(0);
    }
  }

  @Test
  void withoutTheSettingNothingIsAsked(@TempDir Path dir) throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    HttpServer server = ssrServer("/render", 200, RENDERED, received);
    try (Application app = app(Map.of(
        "APP_ENV", "testing",
        "APP_PUBLIC_DIR", dir.toString(),
        "INERTIA_SSR_URL", "http://127.0.0.1:" + server.getAddress().getPort()))) {
      assertThat(TestClient.of(app).get("/posts/1").text()).contains("data-ssr=\"false\"");
      assertThat(received).isEmpty();
    } finally {
      server.stop(0);
    }
  }
}
