package io.belac.larajava.database.model;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Values;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// A small blog to load relationships from, written with plain inserts:
///
/// - users 1 Ada, 2 Bob, 3 Cy (Cy has no profile, posts or roles);
/// - profiles of Ada and Bob;
/// - posts 1 and 2 by Ada, 3 and 4 by Bob; 1 and 3 published;
/// - comments 1 (Bob) and 2 (Cy) on post 1, 3 (Ada) on post 3;
/// - tags 1 java and 2 sql on post 1, java on post 3, 3 unused;
/// - roles 1 admin (Ada) and 2 editor (Ada, Bob);
/// - categories 1 root, 2 and 3 under 1, 4 under 2.
final class Blog {

  static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

  private Blog() {}

  static void seed() {
    DB.table("users").insert(user(1, "Ada"), user(2, "Bob"), user(3, "Cy"));
    DB.table("profiles").insert(
        Values.of("id", 1, "user_id", 1, "bio", "Ada's"),
        Values.of("id", 2, "user_id", 2, "bio", "Bob's"));
    DB.table("posts").insert(
        post(1, 1, "Ada one", AT.plusSeconds(10)),
        post(2, 1, "Ada two", null),
        post(3, 2, "Bob one", AT.plusSeconds(30)),
        post(4, 2, "Bob two", null));
    DB.table("comments").insert(
        comment(1, 1, 2, "Nice"), comment(2, 1, 3, "Great"), comment(3, 3, 1, "Hm"));
    DB.table("tags").insert(
        Values.of("id", 1, "name", "java"), Values.of("id", 2, "name", "sql"),
        Values.of("id", 3, "name", "unused"));
    DB.table("post_tag").insert(
        Values.of("post_id", 1, "tag_id", 1), Values.of("post_id", 1, "tag_id", 2),
        Values.of("post_id", 3, "tag_id", 1));
    DB.table("roles").insert(Values.of("id", 1, "name", "admin"),
        Values.of("id", 2, "name", "editor"));
    DB.table("role_members").insert(
        Values.of("role_id", 1, "member_id", 1), Values.of("role_id", 2, "member_id", 1),
        Values.of("role_id", 2, "member_id", 2));
    DB.table("categories").insert(
        Values.of("id", 1, "parent_id", null, "name", "root"),
        Values.of("id", 2, "parent_id", 1, "name", "a"),
        Values.of("id", 3, "parent_id", 1, "name", "b"),
        Values.of("id", 4, "parent_id", 2, "name", "a1"));
  }

  static Values user(long id, String name) {
    return Values.of("id", id, "name", name, "email", name + "@x.test", "created_at", AT,
        "updated_at", AT);
  }

  static Values post(long id, long userId, String title, @Nullable Instant publishedAt) {
    return Values.of("id", id, "user_id", userId, "title", title, "status",
        publishedAt == null ? "DRAFT" : "PUBLISHED", "published_at", publishedAt,
        "created_at", AT, "updated_at", AT);
  }

  private static Values comment(long id, long postId, long authorId, String body) {
    return Values.of("id", id, "post_id", postId, "author_id", authorId, "content", body,
        "created_at", AT);
  }
}
