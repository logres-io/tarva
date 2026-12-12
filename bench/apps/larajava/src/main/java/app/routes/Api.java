package app.routes;

import app.handlers.Comments;
import app.handlers.Hello;
import app.handlers.Posts;
import io.belac.larajava.routing.Router;

/// The six benchmark routes, under `/api`.
public final class Api {

  private Api() {}

  public static void routes(Router router) {
    router.prefix("/api").name("api.").group(api -> {
      api.get("/text", Hello::text).name("text");
      api.get("/json", Hello::json).name("json");
      api.get("/echo/{name}/{number}", Hello::echo).name("echo").whereNumber("number");
      api.get("/posts", Posts::index).name("posts.index");
      api.get("/posts/{post}", Posts::show).name("posts.show");
      api.post("/posts/{post}/comments", Comments::store).name("comments.store");
    });
  }
}
