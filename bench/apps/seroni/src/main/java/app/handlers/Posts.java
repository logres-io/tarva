package app.handlers;

import app.models.Post;
import app.models.Post_;
import dev.seroni.database.model.Models;
import dev.seroni.database.pagination.Page;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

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
