package io.belac.larajava.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RouterTest {

  private static Handler text(String body) {
    return request -> Response.text(body);
  }

  private static RouteTable compile(Router router) {
    return router.compile(new MiddlewareRegistry());
  }

  private static String call(RouteTable table, Method method, String path) throws Exception {
    RouteMatch m = table.match(method, path);
    if (m instanceof RouteFound f) {
      return f.handler().handle(Request.of(method, path).withRoute(f.route().name(), f.params()))
          .bodyText();
    }
    return m.getClass().getSimpleName();
  }

  @Test
  void literalPathsBeatParametersWhateverTheOrder() throws Exception {
    Router r = new Router();
    r.get("/posts/{post}", req -> Response.text("show " + req.param("post")));
    r.get("/posts/create", text("create"));
    RouteTable t = compile(r);

    assertThat(call(t, Method.GET, "/posts/create")).isEqualTo("create");
    assertThat(call(t, Method.GET, "/posts/42")).isEqualTo("show 42");
  }

  @Test
  void decodesParametersAndIgnoresATrailingSlash() throws Exception {
    Router r = new Router();
    r.get("/files/{name}", req -> Response.text(req.param("name")));
    RouteTable t = compile(r);

    assertThat(call(t, Method.GET, "/files/caf%C3%A9%20menu/")).isEqualTo("café menu");
    assertThat(t.match(Method.GET, "/files/bad%zz")).isInstanceOf(RouteNotFound.class);
  }

  @Test
  void constraintsMustMatchTheWholeValue() {
    Router r = new Router();
    r.get("/users/{id}", text("user")).whereNumber("id");
    RouteTable t = compile(r);

    assertThat(t.match(Method.GET, "/users/12")).isInstanceOf(RouteFound.class);
    assertThat(t.match(Method.GET, "/users/12a")).isInstanceOf(RouteNotFound.class);
  }

  @Test
  void headFallsBackToGetAndWrongMethodsAreListed() {
    Router r = new Router();
    r.get("/things", text("list"));
    r.post("/things", text("store"));
    RouteTable t = compile(r);

    assertThat(t.match(Method.HEAD, "/things")).isInstanceOf(RouteFound.class);
    RouteMatch m = t.match(Method.DELETE, "/things");
    assertThat(m).isInstanceOf(MethodNotAllowed.class);
    assertThat(((MethodNotAllowed) m).allowHeader()).isEqualTo("GET, HEAD, POST");
  }

  @Test
  void groupsAddPrefixNamesAndMiddlewareInOrder() throws Exception {
    List<String> seen = new ArrayList<>();
    Middleware outer = (req, next) -> { seen.add("outer"); return next.handle(req); };
    Middleware inner = (req, next) -> { seen.add("inner"); return next.handle(req); };
    MiddlewareRegistry registry = new MiddlewareRegistry()
        .alias("outer", outer)
        .alias("inner", inner)
        .group("api", "outer");
    Router r = new Router();
    r.prefix("/api").name("api.").middleware("api").group(api ->
        api.prefix("/v1").name("v1.").group(v1 ->
            v1.get("/time", req -> { seen.add("handler"); return Response.text("t"); })
                .name("time")
                .middleware("inner")));
    RouteTable t = r.compile(registry);

    RouteFound f = (RouteFound) t.match(Method.GET, "/api/v1/time");
    assertThat(f.route().name()).isEqualTo("api.v1.time");
    assertThat(f.route().middleware()).containsExactly("api", "inner");
    f.handler().handle(Request.of(Method.GET, "/api/v1/time"));
    assertThat(seen).containsExactly("outer", "inner", "handler");
  }

  @Test
  void generatesUrlsFromNames() {
    Router r = new Router();
    r.get("/posts/{post}/comments/{comment}", text("c")).name("comments.show");
    r.get("/search", text("s")).name("search");
    UrlGenerator urls = compile(r).urls();

    assertThat(urls.route("comments.show", "post", 7, "comment", "a b"))
        .isEqualTo("/posts/7/comments/a%20b");
    assertThat(urls.route("search", "q", "café & co", "page", 2))
        .isEqualTo("/search?q=caf%C3%A9+%26+co&page=2");
    assertThatThrownBy(() -> urls.route("comments.show", "post", 7))
        .hasMessageContaining("{comment}");
    assertThatThrownBy(() -> urls.route("nope")).hasMessageContaining("no route is named");
  }

  @Test
  void refusesMistakesAtStartup() {
    Router dup = new Router();
    dup.get("/a/{x}", text("1"));
    dup.get("/a/{y}", text("2"));
    assertThatThrownBy(() -> compile(dup)).hasMessageContaining("defined twice");

    Router names = new Router();
    names.get("/a", text("1")).name("same");
    names.get("/b", text("2")).name("same");
    assertThatThrownBy(() -> compile(names)).hasMessageContaining("used twice");

    Router unknown = new Router();
    unknown.get("/a", text("1")).middleware("auth");
    assertThatThrownBy(() -> compile(unknown)).hasMessageContaining("'auth', which is not registered");

    Router mixed = new Router();
    mixed.get("/file-{id}.json", text("1"));
    assertThatThrownBy(() -> compile(mixed)).hasMessageContaining("either text or one {parameter}");

    Router badWhere = new Router();
    badWhere.get("/a/{id}", text("1")).whereNumber("other");
    assertThatThrownBy(() -> compile(badWhere)).hasMessageContaining("names no parameter");
  }

  @Test
  void groupCyclesAreCaught() {
    MiddlewareRegistry registry = new MiddlewareRegistry().group("a", "b").group("b", "a");
    Router r = new Router();
    r.get("/x", text("x")).middleware("a");
    assertThatThrownBy(() -> r.compile(registry)).hasMessageContaining("contains itself");
  }

  @Test
  void listsRoutesForTheConsole() {
    Router r = new Router();
    r.match(Set.of(Method.PUT, Method.PATCH), "/posts/{post}", text("u")).name("posts.update");
    Route route = compile(r).routes().getFirst();

    assertThat(route.methods()).containsExactly(Method.PUT, Method.PATCH);
    assertThat(route.uri()).isEqualTo("/posts/{post}");
    assertThat(route.name()).isEqualTo("posts.update");
  }
}
