package app.handlers;

import app.http.requests.StorePost;
import app.http.requests.UpdatePost;
import app.models.Post;
import app.models.Post_;
import app.services.Services;
import io.belac.larajava.database.Values;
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
    Post post = Models.fromRoute(Post.class, "post");
    return Response.json(Models.load(post, "user", "comments.user"));
  }

  /// `POST /api/posts`
  public static Response store(Request request) {
    StorePost form = request.validate(StorePost.class);
    Post post = Models.create(Post.class, Values.of(
        Post_.USER_ID, form.userId(),
        Post_.TITLE, form.title(),
        Post_.BODY, form.body()));
    return Response.json(201, post);
  }

  /// `PUT /api/posts/{post}`
  public static Response update(Request request) {
    Post post = Models.fromRoute(Post.class, "post");
    UpdatePost form = request.validate(UpdatePost.class);
    return Response.json(Models.update(post, Values.ofPresent(
        Post_.TITLE, form.title(),
        Post_.BODY, form.body())));
  }

  /// `DELETE /api/posts/{post}`
  public static Response destroy(Request request) {
    Models.delete(Models.fromRoute(Post.class, "post"));
    return Response.noContent();
  }

  /// `POST /api/posts/{post}/publish`
  public static Response publish(Request request) {
    Post post = Models.fromRoute(Post.class, "post");
    Values published = Values.of(Post_.PUBLISHED_AT, Services.from().clock().instant());
    return Response.json(Models.update(post, published));
  }
}
