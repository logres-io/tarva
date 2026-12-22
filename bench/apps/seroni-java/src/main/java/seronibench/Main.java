package seronibench;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.logres.seroni.core.App;
import io.logres.seroni.database.Databases;
import io.logres.seroni.http.Http;
import io.logres.seroni.http.Json;
import io.logres.seroni.http.Request;
import io.logres.seroni.http.Response;
import io.logres.seroni.http.Routes;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

public final class Main {

  public record UserDto(
      long id,
      String name,
      String email,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("updated_at") Instant updatedAt) {}

  public record PostDto(
      long id,
      @JsonProperty("user_id") long userId,
      String title,
      String body,
      @JsonProperty("published_at") @Nullable Instant publishedAt,
      @JsonProperty("last_commented_at") @Nullable Instant lastCommentedAt,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("updated_at") Instant updatedAt) {}

  public record PostListItemDto(
      long id,
      @JsonProperty("user_id") long userId,
      String title,
      String body,
      @JsonProperty("published_at") @Nullable Instant publishedAt,
      @JsonProperty("last_commented_at") @Nullable Instant lastCommentedAt,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("updated_at") Instant updatedAt,
      @Nullable UserDto user,
      @JsonProperty("comments_count") long commentsCount) {}

  public record PaginatedPostsDto(
      List<PostListItemDto> data,
      @JsonProperty("current_page") int currentPage,
      @JsonProperty("per_page") int perPage,
      long total,
      @JsonProperty("last_page") int lastPage,
      @Nullable Integer from,
      @Nullable Integer to) {}

  public record CommentDto(
      long id,
      @JsonProperty("post_id") long postId,
      @JsonProperty("user_id") long userId,
      String body,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("updated_at") Instant updatedAt) {}

  public record StoreCommentReq(
      @Nullable String body, @JsonProperty("user_id") @Nullable Long userId) {}

  private Main() {}

  public static void main(String[] args) throws InterruptedException {
    App app = App.create("seroni-bench");
    Databases.declare(app);
    Http.declare(app);
    App.LaunchResult<Void> result =
        app.launchAction(
            args,
            boot -> {
              Databases dbs = Databases.build(boot);
              DataSource ds = dbs.defaultInstance().dataSource();
              Http.Server http = Http.build(boot);
              registerRoutes(http.routes().forModule("api"), ds);
            });
    switch (result) {
      case App.LaunchResult.Ran<Void> ran -> System.exit(ran.exitCode());
      case App.LaunchResult.Started<Void> started -> {
        java.util.concurrent.CountDownLatch stop = new java.util.concurrent.CountDownLatch(1);
        Runtime.getRuntime()
            .addShutdownHook(
                new Thread(
                    () -> {
                      started.running().close();
                      stop.countDown();
                    }));
        stop.await();
      }
    }
  }

  private static void registerRoutes(Routes routes, DataSource ds) {
    routes.get("/api/text", req -> Response.text(200, "Hello World"));

    routes.get("/api/json", req -> Response.ok(Map.of("message", "Hello World")));

    routes.get(
        "/api/echo/{name}/{number}",
        req -> {
          String name = req.pathParam("name");
          String number = req.pathParam("number");
          if (number.isEmpty() || !allDigits(number)) {
            return Response.json(404, Map.of("message", "Not found."));
          }
          return Response.text(200, "name=" + name + " number=" + number);
        });

    routes.get("/api/posts", req -> listPosts(req, ds));
    routes.get("/api/posts/{post}", req -> showPost(req, ds));
    routes.post("/api/posts/{post}/comments", req -> storeComment(req, ds));
  }

  private static Response listPosts(Request req, DataSource ds) {
    int page = Math.max(1, req.queryInt("page", 1));
    int perPage = 15;
    int offset = (page - 1) * perPage;

    try (Connection conn = ds.getConnection()) {
      long total;
      try (PreparedStatement ps =
              conn.prepareStatement("SELECT COUNT(*) FROM posts WHERE published_at IS NOT NULL");
          ResultSet rs = ps.executeQuery()) {
        rs.next();
        total = rs.getLong(1);
      }

      List<PostDto> rawPosts = new ArrayList<>(perPage);
      List<Long> postIds = new ArrayList<>(perPage);
      Set<Long> userIds = new LinkedHashSet<>();

      try (PreparedStatement ps =
          conn.prepareStatement(
              "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at "
                  + "FROM posts WHERE published_at IS NOT NULL ORDER BY published_at DESC LIMIT ? OFFSET ?")) {
        ps.setInt(1, perPage);
        ps.setInt(2, offset);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            PostDto p = readPost(rs);
            rawPosts.add(p);
            postIds.add(p.id());
            userIds.add(p.userId());
          }
        }
      }

      Map<Long, UserDto> usersById = new HashMap<>();
      Map<Long, Long> countsByPost = new HashMap<>();

      if (!rawPosts.isEmpty()) {
        Array userArr = conn.createArrayOf("bigint", userIds.toArray(new Long[0]));
        try (PreparedStatement ps =
            conn.prepareStatement(
                "SELECT id, name, email, created_at, updated_at FROM users WHERE id = ANY(?)")) {
          ps.setArray(1, userArr);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              UserDto u =
                  new UserDto(
                      rs.getLong(1),
                      rs.getString(2),
                      rs.getString(3),
                      toInstant(rs.getTimestamp(4)),
                      toInstant(rs.getTimestamp(5)));
              usersById.put(u.id(), u);
            }
          }
        } finally {
          userArr.free();
        }

        Array postArr = conn.createArrayOf("bigint", postIds.toArray(new Long[0]));
        try (PreparedStatement ps =
            conn.prepareStatement(
                "SELECT post_id, COUNT(*) FROM comments WHERE post_id = ANY(?) GROUP BY post_id")) {
          ps.setArray(1, postArr);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              countsByPost.put(rs.getLong(1), rs.getLong(2));
            }
          }
        } finally {
          postArr.free();
        }
      }

      List<PostListItemDto> data = new ArrayList<>(rawPosts.size());
      for (PostDto p : rawPosts) {
        data.add(
            new PostListItemDto(
                p.id(),
                p.userId(),
                p.title(),
                p.body(),
                p.publishedAt(),
                p.lastCommentedAt(),
                p.createdAt(),
                p.updatedAt(),
                usersById.get(p.userId()),
                countsByPost.getOrDefault(p.id(), 0L)));
      }

      int lastPage = (int) Math.max(1L, (total + perPage - 1) / perPage);
      Integer from = data.isEmpty() ? null : offset + 1;
      Integer to = data.isEmpty() ? null : offset + data.size();
      return Response.ok(
          new PaginatedPostsDto(data, page, perPage, total, lastPage, from, to));
    } catch (SQLException e) {
      throw new RuntimeException(e);
    }
  }

  private static Response showPost(Request req, DataSource ds) {
    long id = parsePositiveLong(req.pathParam("post"));
    if (id <= 0) {
      return Response.json(404, Map.of("message", "Post not found."));
    }
    try (Connection conn = ds.getConnection();
        PreparedStatement ps =
            conn.prepareStatement(
                "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at "
                    + "FROM posts WHERE id = ?")) {
      ps.setLong(1, id);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return Response.json(404, Map.of("message", "Post not found."));
        }
        return Response.ok(readPost(rs));
      }
    } catch (SQLException e) {
      throw new RuntimeException(e);
    }
  }

  private static Response storeComment(Request req, DataSource ds) {
    long postId = parsePositiveLong(req.pathParam("post"));
    if (postId <= 0) {
      return Response.json(404, Map.of("message", "Post not found."));
    }

    StoreCommentReq payload;
    try {
      payload = Json.mapper().readValue(req.body(), StoreCommentReq.class);
    } catch (Exception e) {
      return Response.json(
          422, Map.of("message", "Invalid JSON body.", "errors", Map.of("body", List.of("Invalid JSON."))));
    }

    try (Connection conn = ds.getConnection()) {
      boolean postExists;
      try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM posts WHERE id = ?")) {
        ps.setLong(1, postId);
        try (ResultSet rs = ps.executeQuery()) {
          postExists = rs.next();
        }
      }
      if (!postExists) {
        return Response.json(404, Map.of("message", "Post not found."));
      }

      Map<String, List<String>> errors = new LinkedHashMap<>();
      String body = payload.body() == null ? "" : payload.body().trim();
      if (body.isEmpty()) {
        errors.put("body", List.of("The body field is required."));
      }
      Long userId = payload.userId();
      if (userId == null || userId <= 0) {
        errors.put("user_id", List.of("The user_id field is required."));
      } else {
        boolean userExists;
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM users WHERE id = ?")) {
          ps.setLong(1, userId);
          try (ResultSet rs = ps.executeQuery()) {
            userExists = rs.next();
          }
        }
        if (!userExists) {
          errors.put("user_id", List.of("The selected user_id is invalid."));
        }
      }
      if (!errors.isEmpty()) {
        return Response.json(
            422, Map.of("message", "The given data was invalid.", "errors", errors));
      }

      Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      Timestamp ts = Timestamp.from(now);
      conn.setAutoCommit(false);
      try {
        CommentDto created;
        try (PreparedStatement ps =
            conn.prepareStatement(
                "INSERT INTO comments (post_id, user_id, body, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?) RETURNING id")) {
          ps.setLong(1, postId);
          ps.setLong(2, userId);
          ps.setString(3, body);
          ps.setTimestamp(4, ts);
          ps.setTimestamp(5, ts);
          try (ResultSet rs = ps.executeQuery()) {
            rs.next();
            created = new CommentDto(rs.getLong(1), postId, userId, body, now, now);
          }
        }
        try (PreparedStatement ps =
            conn.prepareStatement(
                "UPDATE posts SET last_commented_at = ?, updated_at = ? WHERE id = ?")) {
          ps.setTimestamp(1, ts);
          ps.setTimestamp(2, ts);
          ps.setLong(3, postId);
          ps.executeUpdate();
        }
        conn.commit();
        return Response.json(201, created);
      } catch (SQLException e) {
        conn.rollback();
        throw e;
      } finally {
        conn.setAutoCommit(true);
      }
    } catch (SQLException e) {
      throw new RuntimeException(e);
    }
  }

  private static PostDto readPost(ResultSet rs) throws SQLException {
    return new PostDto(
        rs.getLong(1),
        rs.getLong(2),
        rs.getString(3),
        rs.getString(4),
        toNullableInstant(rs.getTimestamp(5)),
        toNullableInstant(rs.getTimestamp(6)),
        toInstant(rs.getTimestamp(7)),
        toInstant(rs.getTimestamp(8)));
  }

  private static Instant toInstant(Timestamp ts) {
    return ts.toInstant();
  }

  private static @Nullable Instant toNullableInstant(@Nullable Timestamp ts) {
    return ts == null ? null : ts.toInstant();
  }

  private static boolean allDigits(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < '0' || c > '9') return false;
    }
    return true;
  }

  private static long parsePositiveLong(String s) {
    if (s.isEmpty() || !allDigits(s)) return -1;
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      return -1;
    }
  }
}
