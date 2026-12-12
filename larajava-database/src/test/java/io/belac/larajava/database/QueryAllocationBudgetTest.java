package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.database.model.Models;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/// Guards the bytes the database layer allocates per query, on SQLite: the pool's proxies,
/// building the SQL, binding, reading and mapping (see docs/performance.md).
///
/// Each budget is on the framework's overhead: the bytes of a call minus the bytes of plain
/// JDBC doing the same work by hand on a bare connection, measured in the same run. The
/// driver's own share (preparing, executing, reading the values) then cancels out, so a
/// different sqlite-jdbc or JIT moves the budgets little; what they catch is a regression in
/// the framework, such as a new object per query. The budgets are about 1.5 times what was
/// measured. Bytes are counted on the calling platform thread (the JVM does not count them
/// per virtual thread), as the smallest average of several rounds after a warm-up, so a
/// round slowed by compilation or another test's garbage does not count.
class QueryAllocationBudgetTest {

  private static final com.sun.management.ThreadMXBean THREADS =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
  private static final String ONE =
      "select id, user_id, title, votes from budget_posts where id = ?";
  private static final String TEN =
      "select id, user_id, title, votes from budget_posts where user_id = ?";

  private static TestDatabase t;
  private static Connection plain;
  private static PreparedStatement plainOneStmt;
  private static PreparedStatement plainTenStmt;
  private static PreparedStatement plainUpdateStmt;
  private static PreparedStatement plainCountStmt;
  private static long plainOneRow;
  private static long plainTenRows;
  private static long plainUpdate;
  private static long plainCount;

  @BeforeAll
  static void open() throws Exception {
    // With debug logging on, every statement is also logged, which is not what is budgeted.
    Assumptions.assumeFalse(
        LoggerFactory.getLogger(Database.class).isDebugEnabled(),
        "query budgets are measured with debug logging off");
    t = TestDatabase.open();
    t.unprepared("create table budget_posts (id integer primary key autoincrement,"
        + " user_id integer not null, title text not null, votes integer not null)");
    t.run(() -> {
      for (int i = 0; i < 50; i++) {
        DB.exec("insert into budget_posts (user_id, title, votes) values (?, ?, ?)",
            i % 5, "Post " + i, i);
      }
    });
    plain = DriverManager.getConnection("jdbc:sqlite:" + t.file());
    plainOneStmt = plain.prepareStatement(ONE);
    plainTenStmt = plain.prepareStatement(TEN);
    plainUpdateStmt = plain.prepareStatement("update budget_posts set votes = ? where id = ?");
    plainCountStmt = plain.prepareStatement("select count(*) from budget_posts");
    plainOneRow = bytesPerCall(QueryAllocationBudgetTest::plainRow);
    plainTenRows = bytesPerCall(() -> plainRows(3));
    plainUpdate = bytesPerCall(() -> {
      plainUpdateStmt.setLong(1, 7);
      plainUpdateStmt.setLong(2, 7);
      int rows = plainUpdateStmt.executeUpdate();
      plainUpdateStmt.clearParameters();
      return rows;
    });
    plainCount = bytesPerCall(() -> {
      try (ResultSet rs = plainCountStmt.executeQuery()) {
        rs.next();
        return rs.getLong(1);
      }
    });
  }

  @AfterAll
  static void close() throws SQLException {
    if (plainOneStmt != null) {
      plainOneStmt.close();
    }
    if (plainTenStmt != null) {
      plainTenStmt.close();
    }
    if (plainUpdateStmt != null) {
      plainUpdateStmt.close();
    }
    if (plainCountStmt != null) {
      plainCountStmt.close();
    }
    if (plain != null) {
      plain.close();
    }
    if (t != null) {
      t.close();
    }
  }

  /// Plain JDBC with a reused prepared statement: bind, execute, read each column by index.
  private static BudgetRow plainRow() throws SQLException {
    plainOneStmt.setLong(1, 7);
    try (ResultSet rs = plainOneStmt.executeQuery()) {
      rs.next();
      return new BudgetRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4));
    } finally {
      plainOneStmt.clearParameters();
    }
  }

  /// [#plainRow()] for every row, into a list.
  private static List<BudgetRow> plainRows(long value) throws SQLException {
    List<BudgetRow> rows = new ArrayList<>();
    plainTenStmt.setLong(1, value);
    try (ResultSet rs = plainTenStmt.executeQuery()) {
      while (rs.next()) {
        rows.add(new BudgetRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4)));
      }
    } finally {
      plainTenStmt.clearParameters();
    }
    return rows;
  }

  /// The fewest bytes one call allocated on average over a round, after a warm-up.
  private static long bytesPerCall(Callable<?> call) throws Exception {
    assertThat(Thread.currentThread().isVirtual()).as("measured on a platform thread").isFalse();
    long thread = Thread.currentThread().threadId();
    for (int i = 0; i < 12_000; i++) {
      call.call();
    }
    int runs = 1_000;
    long best = Long.MAX_VALUE;
    for (int round = 0; round < 8; round++) {
      long before = THREADS.getThreadAllocatedBytes(thread);
      for (int i = 0; i < runs; i++) {
        call.call();
      }
      best = Math.min(best, (THREADS.getThreadAllocatedBytes(thread) - before) / runs);
    }
    return best;
  }

  /// The bytes `call` allocates beyond `baseline`, measured with the database bound.
  private static long overhead(Callable<?> call, long baseline) throws Exception {
    return t.call(() -> bytesPerCall(call)) - baseline;
  }

  @Test
  void aRawSelectIntoARecordStaysUnderItsBudget() throws Exception {
    long bytes = overhead(() -> DB.selectOne(BudgetRow.class, ONE, 7L), plainOneRow);
    assertThat(bytes).as("bytes over plain JDBC, DB.selectOne into a record").isLessThan(480);
  }

  @Test
  void aBuilderFirstIntoARecordStaysUnderItsBudget() throws Exception {
    long bytes = overhead(
        () -> DB.table("budget_posts").whereEq("id", 7L).first(BudgetRow.class), plainOneRow);
    // `select *`: most of this is sqlite-jdbc reading the four column labels (136 B each).
    assertThat(bytes).as("bytes over plain JDBC, table().whereEq().first()").isLessThan(2_050);
  }

  @Test
  void aBuilderGetOfTenRecordsStaysUnderItsBudget() throws Exception {
    long bytes = overhead(
        () -> DB.table("budget_posts").whereEq("user_id", 3L).get(BudgetRow.class),
        plainTenRows);
    assertThat(bytes).as("bytes over plain JDBC, table().whereEq().get(), ten rows")
        .isLessThan(2_700);
  }

  @Test
  void aBuilderCountStaysUnderItsBudget() throws Exception {
    long bytes = overhead(() -> DB.table("budget_posts").count(), plainCount);
    assertThat(bytes).as("bytes over plain JDBC, table().count()").isLessThan(950);
  }

  @Test
  void findingAModelStaysUnderItsBudget() throws Exception {
    long bytes = overhead(() -> Models.find(BudgetPost.class, 7L), plainOneRow);
    assertThat(bytes).as("bytes over plain JDBC, Models.find").isLessThan(680);
  }

  @Test
  void aModelQueryOfTenRowsStaysUnderItsBudget() throws Exception {
    long bytes = overhead(
        () -> Models.query(BudgetPost.class).whereEq("user_id", 3L).get(), plainTenRows);
    assertThat(bytes).as("bytes over plain JDBC, Models.query().whereEq().get(), ten rows")
        .isLessThan(1_700);
  }

  @Test
  void savingAModelStaysUnderItsBudget() throws Exception {
    BudgetPost post = t.call(() -> Models.find(BudgetPost.class, 7L));
    long bytes = overhead(() -> Models.save(post), plainUpdate);
    assertThat(bytes).as("bytes over plain JDBC, Models.save").isLessThan(360);
  }
}
