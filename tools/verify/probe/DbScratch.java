import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.sql.*;

/// Scratch measurements of driver and pool costs, outside the framework.
public class DbScratch {
  static final com.sun.management.ThreadMXBean TM =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
  interface Body { Object run() throws Exception; }
  static long measure(Body b) throws Exception {
    for (int i = 0; i < 30_000; i++) b.run();
    long id = Thread.currentThread().threadId();
    long before = TM.getThreadAllocatedBytes(id);
    for (int i = 0; i < 50_000; i++) b.run();
    return (TM.getThreadAllocatedBytes(id) - before) / 50_000;
  }
  static final String Q = "select id, user_id, title, votes from posts where id = ?";
  static Object one(Connection c, boolean labels) throws Exception {
    try (PreparedStatement ps = c.prepareStatement(Q)) {
      ps.setLong(1, 7);
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        if (labels) { ResultSetMetaData md = rs.getMetaData(); for (int i = 1; i <= 4; i++) md.getColumnLabel(i); }
        return new PostRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4));
      }
    }
  }
  public static void main(String[] a) throws Exception {
    Path dir = Files.createTempDirectory("probe");
    String file = dir.resolve("p.db").toString();
    try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
      c.createStatement().executeUpdate("create table posts (id integer primary key autoincrement, user_id integer not null, title text not null, votes integer not null)");
      for (int i = 0; i < 50; i++) c.createStatement().executeUpdate("insert into posts (user_id, title, votes) values (" + (i % 5) + ", 'Post " + i + "', " + i + ")");
      System.out.println("bare                 : " + measure(() -> one(c, false)));
      System.out.println("bare + 4 labels      : " + measure(() -> one(c, true)));
      PreparedStatement kept = c.prepareStatement(Q);
      System.out.println("bare, statement kept : " + measure(() -> {
        kept.clearParameters();
        kept.setLong(1, 7);
        try (ResultSet rs = kept.executeQuery()) {
          rs.next();
          return new PostRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4));
        }
      }));
      kept.close();
    }
    HikariConfig h = new HikariConfig();
    h.setJdbcUrl("jdbc:sqlite:" + file);
    h.setMaximumPoolSize(2);
    try (HikariDataSource ds = new HikariDataSource(h)) {
      System.out.println("pool getConnection   : " + measure(() -> { try (Connection c = ds.getConnection()) { return c; } }));
      System.out.println("pool one             : " + measure(() -> { try (Connection c = ds.getConnection()) { return one(c, false); } }));
      try (Connection held = ds.getConnection()) {
        System.out.println("held proxy one       : " + measure(() -> one(held, false)));
      }
    }
  }
}
