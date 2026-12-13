package app.handlers;

import app.http.requests.StoreComment;
import app.models.Comment;
import app.models.Comment_;
import app.models.Post;
import app.models.Post_;
import dev.seroni.database.DB;
import dev.seroni.database.Values;
import dev.seroni.database.model.Models;
import dev.seroni.foundation.Current;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

/// Comment handlers.
public final class Comments {

  private Comments() {}

  /// `POST /api/posts/{post}/comments`: stores the comment and stamps the post, together.
  public static Response store(Request request) throws Exception {
    Post post = Models.fromRoute(Post.class, "post");
    StoreComment form = request.validate(StoreComment.class);
    Comment comment = DB.transactionValue(() -> {
      Comment created = Models.create(Comment.class, Values.of(
          Comment_.POST_ID, post.id(),
          Comment_.USER_ID, form.userId(),
          Comment_.BODY, form.body()));
      Models.update(post, Values.of(Post_.LAST_COMMENTED_AT, Current.app().clock().instant()));
      return created;
    });
    return Response.json(201, comment);
  }
}
