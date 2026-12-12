import io.belac.larajava.config.Env;
import io.belac.larajava.database.*;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.foundation.Application;
import java.nio.file.*;
import java.util.Map;

/// Runs one probe shape in a loop, for allocation profiling with JFR: `java ... DbShape find`.
public class DbShape {
  public static void main(String[] a) throws Exception {
    String shape = a[0];
    int n = a.length > 1 ? Integer.parseInt(a[1]) : 2_000_000;
    Path dir = Files.createTempDirectory("probe");
    String file = dir.resolve("p.db").toString();
    Application app = Application.configure(Env.of(Map.of("DATABASE_URL", "sqlite:///" + file)))
        .withServices(Database.KEY, Database::boot).build();
    app.call(() -> {
      Database db = DB.connection();
      db.unprepared("create table posts (id integer primary key autoincrement, user_id integer not null, title text not null, votes integer not null)");
      for (int i = 0; i < 50; i++) db.exec("insert into posts (user_id, title, votes) values (?, ?, ?)", i % 5, "Post " + i, i);
      java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
      Values votes = Values.of("votes", 7L);
      ProbePost post = Models.find(ProbePost.class, 7L);
      Object sink = null;
      for (int i = 0; i < n; i++) {
        sink = switch (shape) {
          case "selectOne" -> db.selectOne(PostRow.class, "select id, user_id, title, votes from posts where id = ?", 7L);
          case "first" -> db.table("posts").whereEq("id", 7L).first(PostRow.class);
          case "get" -> db.table("posts").whereEq("user_id", 3L).get(PostRow.class);
          case "find" -> Models.find(ProbePost.class, 7L);
          case "mget" -> Models.query(ProbePost.class).whereEq("user_id", 3L).get();
          case "count" -> db.table("posts").count();
          case "update" -> db.table("posts").whereEq("id", 7L).update(votes);
          case "save" -> Models.save(post);
          case "plain" -> {
            try (java.sql.PreparedStatement ps = c.prepareStatement("select id, user_id, title, votes from posts where id = ?")) {
              ps.setLong(1, 7);
              try (java.sql.ResultSet rs = ps.executeQuery()) { rs.next(); yield new PostRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4)); }
            }
          }
          default -> throw new IllegalArgumentException(shape);
        };
      }
      return sink;
    });
    app.close();
  }
}
