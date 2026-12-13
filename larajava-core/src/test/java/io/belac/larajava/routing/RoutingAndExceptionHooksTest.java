package io.belac.larajava.routing;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class RoutingAndExceptionHooksTest {

  @Test
  void resourceSingletonNestedParameterizedMiddlewareLimitsAndRouteRef() throws Exception {
    AtomicReference<RouteRef> showRef = new AtomicReference<>();

    try (Application app = Application.configure(Env.of(Map.of("APP_URL", "https://app.test")))
        .withMiddleware(m -> m.parameterized("header", arg -> (req, next) -> {
          String[] kv = arg.split("=", 2);
          return next.handle(req).withHeader(kv[0], kv[1]);
        }))
        .withRouting(router -> {
          router.apiResource("posts", r -> r
              .index(req -> Response.text("posts.index"))
              .show(req -> Response.text("post:" + req.param("post")))
              .store(req -> Response.status(201))
              .update(req -> Response.text("updated:" + req.param("post")))
              .destroy(req -> Response.noContent())
              .middleware("header:X-Res=yes"));

          router.resource("photos.comments", r -> r
              .show(req -> Response.text(req.param("photo") + "/" + req.param("comment")))
              .only(ResourceAction.SHOW));

          router.singleton("profile", r -> r
              .show(req -> Response.text("profile.show"))
              .update(req -> Response.text("profile.update")));

          showRef.set(router.get("/items/{item}", req -> Response.text(req.param("item")))
              .name("items.show")
              .ref());

          router.post("/tiny", req -> Response.text("ok")).maxBodyBytes(4);
          router.get("/slow", req -> {
            Thread.sleep(200);
            return Response.text("done");
          }).timeout(Duration.ofMillis(30));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      var idx = client.get("/posts");
      idx.assertOk();
      assertThat(idx.text()).isEqualTo("posts.index");
      assertThat(idx.header("X-Res")).isEqualTo("yes");

      assertThat(client.get("/posts/42").text()).isEqualTo("post:42");
      assertThat(client.post("/posts", "").status()).isEqualTo(201);
      assertThat(client.patch("/posts/42", "").text()).isEqualTo("updated:42");
      assertThat(client.delete("/posts/42").status()).isEqualTo(204);

      assertThat(client.get("/photos/7/comments/9").text()).isEqualTo("7/9");
      assertThat(client.get("/profile").text()).isEqualTo("profile.show");
      assertThat(client.put("/profile", "").text()).isEqualTo("profile.update");

      // Typed RouteRef URL generation
      String url = app.call(() -> showRef.get().url(99));
      assertThat(url).isEqualTo("https://app.test/items/99");

      // Per-route maxBodyBytes and timeout
      assertThat(client.post("/tiny", "1234").status()).isEqualTo(200);
      assertThat(client.post("/tiny", "12345").status()).isEqualTo(413);
      assertThat(client.get("/slow").status()).isEqualTo(504);
    }
  }

  @Test
  void exceptionHooksDontReportReportableAndRenderable() {
    List<String> reported = new ArrayList<>();
    try (Application app = Application.configure(Env.of(Map.of()))
        .withExceptions(e -> e
            .dontReport(IllegalArgumentException.class)
            .reportable(IllegalStateException.class, ex -> reported.add("state:" + ex.getMessage()))
            .renderable(IllegalArgumentException.class, (req, ex) ->
                Response.json(400, Map.of("custom_error", ex.getMessage()))))
        .withRouting(router -> {
          router.get("/bad-arg", req -> {
            throw new IllegalArgumentException("bad input");
          });
          router.get("/boom", req -> {
            throw new IllegalStateException("broke");
          });
          router.get("/not-found", req -> {
            throw HttpException.notFound();
          });
        })
        .build()) {
      TestClient client = TestClient.of(app);

      var bad = client.getJson("/bad-arg");
      assertThat(bad.status()).isEqualTo(400);
      assertThat(bad.json().get("custom_error").stringValue()).isEqualTo("bad input");
      assertThat(reported).isEmpty();

      var boom = client.getJson("/boom");
      assertThat(boom.status()).isEqualTo(500);
      assertThat(reported).containsExactly("state:broke");
    }
  }
}
