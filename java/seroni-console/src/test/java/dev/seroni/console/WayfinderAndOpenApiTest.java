package dev.seroni.console;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.http.Method;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.json.Json;
import dev.seroni.routing.OpenApiGenerator;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

final class WayfinderAndOpenApiTest {

  @Test
  void wayfinderGenerateOutputsTypedTypeScriptHelpersToStdoutAndFile(@TempDir Path dir)
      throws Exception {
    try (Application app = sampleApp()) {
      StringWriter stdout = new StringWriter();
      int code = Console.of(app)
          .out(new PrintWriter(stdout, true))
          .run("wayfinder:generate", "--stdout");

      assertThat(code).isZero();
      assertThat(stdout.toString())
          .contains("export function postsIndex(query?: QueryParams): RouteDefinition<'get'>")
          .contains("export function postsShow(params: { id: string | number }, query?: QueryParams): RouteDefinition<'get'>")
          .contains("export function postsStore(query?: QueryParams): RouteDefinition<'post'>")
          .contains("'posts.show': postsShow");

      Path outFile = dir.resolve("resources/js/routes.ts");
      StringWriter fileOut = new StringWriter();
      int code2 = Console.of(app)
          .projectRoot(dir)
          .out(new PrintWriter(fileOut, true))
          .run("wayfinder:generate", "--out", outFile.toString());

      assertThat(code2).isZero();
      assertThat(Files.exists(outFile)).isTrue();
      assertThat(Files.readString(outFile)).contains("export const routes =");
    }
  }

  @Test
  void openApiGenerateOutputsValid310SpecAndServesHandlerWithInputSchemas() throws Exception {
    try (Application app = sampleApp()) {
      StringWriter stdout = new StringWriter();
      int code = Console.of(app)
          .out(new PrintWriter(stdout, true))
          .run("openapi:generate", "--stdout", "--version", "2.0.0");

      assertThat(code).isZero();
      JsonNode spec = Json.tree(stdout.toString().getBytes());
      assertThat(spec.path("openapi").asString("")).isEqualTo("3.1.0");
      assertThat(spec.path("info").path("title").asString("")).isEqualTo("Demo");
      assertThat(spec.path("info").path("version").asString("")).isEqualTo("2.0.0");
      assertThat(spec.path("paths").path("/posts/{id}").path("get").path("operationId").asString(""))
          .isEqualTo("posts.show");
      assertThat(spec.path("paths").path("/posts/{id}").path("get").path("parameters").get(0).path("name").asString(""))
          .isEqualTo("id");
      assertThat(spec.path("paths").path("/posts").path("post").path("security").isArray()).isTrue();
    }

    // Live handler + @Input schema registration
    OpenApiGenerator gen = OpenApiGenerator.create("Live API", "1.0.0")
        .withInputSchema(new StubInputMeta());

    try (Application app = Application.configure(Env.of(Map.of("APP_NAME", "Live")))
        .withRouting(r -> r.get("/posts/{id}", req -> Response.text("ok")).name("posts.show"))
        .build()) {
      Map<String, Object> doc = gen.build(app.routes());
      String json = Json.string(doc);
      assertThat(json)
          .contains("\"openapi\":\"3.1.0\"")
          .contains("\"schemas\"")
          .contains("\"title\":{\"type\":\"string\"}")
          .contains("\"views\":{\"type\":\"integer\"}")
          .contains("\"required\":[\"title\"]");

      Response served = gen.handler(app).handle(Request.of(Method.GET, "/openapi.json"));
      assertThat(served.status()).isEqualTo(200);
      assertThat(new String(served.bodyBytes())).contains("\"openapi\":\"3.1.0\"");
    }
  }

  private static Application sampleApp() {
    return Application.configure(Env.of(Map.of("APP_NAME", "Demo")))
        .withMiddleware(m -> m.alias("auth", (req, next) -> next.handle(req)))
        .withRouting(r -> {
          r.get("/posts", req -> Response.text("ok")).name("posts.index");
          r.get("/posts/{id}", req -> Response.text("ok")).name("posts.show");
          r.post("/posts", req -> Response.text("ok")).middleware("auth").name("posts.store");
        })
        .build();
  }
}
