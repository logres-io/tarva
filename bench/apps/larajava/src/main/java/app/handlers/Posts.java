package app.handlers;

import app.models.Post;
import app.models.Post_;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.pagination.Page;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// Post handlers.
public final class Posts {

  private Posts() {}

  /// `GET /api/posts`
  public static Response index(Request request) {
    return Response.json(Models.query(Post.class)
        .whereNotNull(Post_.PUBLISHED_AT)
        .latest(Post_.PUBLISHED_AT)
        .with("user")
        .withCount("comments")
        .paginate(Page.fromRequest(15)));
  }

  /// `GET /api/posts/{post}`
  public static Response show(Request request) {
    return Response.json(Models.fromRoute(Post.class, "post"));
  }
}
