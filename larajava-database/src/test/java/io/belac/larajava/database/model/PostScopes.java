package io.belac.larajava.database.model;

/// Reusable query functions for [Post], applied with `ModelQuery.scope`.
final class PostScopes {

  private PostScopes() {}

  /// Published posts: a publication time and the `PUBLISHED` status.
  static ModelQuery<Post> published(ModelQuery<Post> query) {
    return query.whereNotNull(Post_.PUBLISHED_AT).whereEq(Post_.STATUS, PostStatus.PUBLISHED);
  }

  /// Posts with at least 10 votes.
  static ModelQuery<Post> popular(ModelQuery<Post> query) {
    return query.whereGe(Post_.VOTES, 10);
  }
}
