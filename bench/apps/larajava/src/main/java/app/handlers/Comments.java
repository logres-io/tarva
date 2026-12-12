package app.handlers;

import app.http.requests.StoreComment;
import app.models.Comment;
import app.models.Comment_;
import app.models.Post;
import app.models.Post_;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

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
