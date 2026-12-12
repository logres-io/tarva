import io.belac.larajava.config.Env;
import io.belac.larajava.database.*;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.foundation.Application;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.sql.*;
import java.util.Map;

public class DbProbe {
  static final com.sun.management.ThreadMXBean TM =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
  interface Body { Object run() throws Exception; }
  static long measure(Body b, int warm, int n) throws Exception {
    for (int i = 0; i < warm; i++) b.run();
    long id = Thread.currentThread().threadId();
    long before = TM.getThreadAllocatedBytes(id);
    for (int i = 0; i < n; i++) b.run();
    return (TM.getThreadAllocatedBytes(id) - before) / n;
  }
  public static void main(String[] a) throws Exception {
    Path dir = Files.createTempDirectory("probe");
    String file = dir.resolve("p.db").toString();
    Application app = Application.configure(Env.of(Map.of("DATABASE_URL", "sqlite:///" + file)))
        .withServices(Database.KEY, Database::boot).build();
    app.call(() -> {
      Database db = DB.connection();
      db.unprepared("create table posts (id integer primary key autoincrement, user_id integer not null, title text not null, votes integer not null)");
      for (int i = 0; i < 50; i++) db.exec("insert into posts (user_id, title, votes) values (?, ?, ?)", i % 5, "Post " + i, i);
      try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
        System.out.println("plain JDBC, one row by id          : " + measure(() -> {
          try (PreparedStatement ps = c.prepareStatement("select id, user_id, title, votes from posts where id = ?")) {
            ps.setLong(1, 7);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return new PostRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4)); }
          }
        }, 30_000, 50_000) + " B");
        System.out.println("plain JDBC, ten rows               : " + measure(() -> {
          java.util.List<PostRow> out = new java.util.ArrayList<>();
          try (PreparedStatement ps = c.prepareStatement("select id, user_id, title, votes from posts where user_id = ?")) {
            ps.setLong(1, 3);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(new PostRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4))); }
          }
          return out;
        }, 30_000, 50_000) + " B");
      }
      System.out.println("DB.selectOne(record), one row      : " + measure(() -> db.selectOne(PostRow.class, "select id, user_id, title, votes from posts where id = ?", 7L), 30_000, 50_000) + " B");
      System.out.println("table().whereEq().first(record)    : " + measure(() -> db.table("posts").whereEq("id", 7L).first(PostRow.class), 30_000, 50_000) + " B");
      System.out.println("table().whereEq().get(record) x10  : " + measure(() -> db.table("posts").whereEq("user_id", 3L).get(PostRow.class), 30_000, 50_000) + " B");
      System.out.println("Models.find(model), one row        : " + measure(() -> Models.find(ProbePost.class, 7L), 30_000, 50_000) + " B");
      System.out.println("Models.query().whereEq().get() x10 : " + measure(() -> Models.query(ProbePost.class).whereEq("user_id", 3L).get(), 30_000, 50_000) + " B");
      System.out.println("table().count()                    : " + measure(() -> db.table("posts").count(), 30_000, 50_000) + " B");
      // Writes: each sets a column to the value it already has, so the data stays the same.
      try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
        System.out.println("plain JDBC, update by id           : " + measure(() -> {
          try (PreparedStatement ps = c.prepareStatement("update posts set votes = ? where id = ?")) {
            ps.setLong(1, 7);
            ps.setLong(2, 7);
            return ps.executeUpdate();
          }
        }, 30_000, 50_000) + " B");
      }
      System.out.println("DB.exec(update), by id             : " + measure(() -> db.exec("update posts set votes = ? where id = ?", 7L, 7L), 30_000, 50_000) + " B");
      Values votes = Values.of("votes", 7L);
      System.out.println("table().whereEq().update(values)   : " + measure(() -> db.table("posts").whereEq("id", 7L).update(votes), 30_000, 50_000) + " B");
      ProbePost post = Models.find(ProbePost.class, 7L);
      System.out.println("Models.save(model)                 : " + measure(() -> Models.save(post), 30_000, 50_000) + " B");
      return null;
    });
    app.close();
  }
}
