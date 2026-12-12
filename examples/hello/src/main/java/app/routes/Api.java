package app.routes;

import app.handlers.Comments;
import app.handlers.Posts;
import app.handlers.Primes;
import io.belac.larajava.routing.Router;

/// API routes, like `routes/api.go`, under `/api` and named `api.*`. Reading posts is public;
/// everything that writes, and the CPU-heavy primes, sits behind the `api` token group.
public final class Api {

  private Api() {}

  public static void routes(Router router) {
    router.prefix("/api").name("api.").group(api -> {
      api.get("/posts", Posts::index).name("posts.index");
      api.get("/posts/{post}", Posts::show).name("posts.show");

      api.middleware("api").group(secured -> {
        secured.post("/posts", Posts::store).name("posts.store");
        secured.put("/posts/{post}", Posts::update).name("posts.update");
        secured.delete("/posts/{post}", Posts::destroy).name("posts.destroy");
        secured.post("/posts/{post}/publish", Posts::publish).name("posts.publish");
        secured.post("/posts/{post}/comments", Comments::store).name("comments.store");
        secured.get("/primes/{limit}", Primes::count).name("primes").whereNumber("limit");
      });
    });
  }
}
