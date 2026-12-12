package io.belac.larajava.database.vertx;

import com.sun.management.ThreadMXBean;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.Tasks;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/// Head-to-head PostgreSQL 18 benchmark comparing `Database` (JDBC + HikariCP + pgjdbc) vs
/// `VertxDatabase` (Vert.x 5 PG client with 1 event loop, prepared-statement cache, and
/// pipelining).
///
/// Opt-in so regular builds stay fast:
/// `mise exec -- ./gradlew :larajava-database-vertx:test -Dlarajava.benchmark=true`
@Tag("benchmark")
final class VertxVsJdbcBenchmark {

  private static final ThreadMXBean THREAD_MX = (ThreadMXBean) ManagementFactory.getThreadMXBean();

  @Test
  void benchmarkJdbcVsVertxOnPostgres18() throws Exception {
    Assumptions.assumeTrue(
        Boolean.getBoolean("larajava.benchmark"),
        "Pass -Dlarajava.benchmark=true to run the JDBC vs Vert.x PostgreSQL benchmark");

    try (EphemeralPostgres pg = EphemeralPostgres.startIfAvailable()) {
      Assumptions.assumeTrue(pg != null, "Docker/PostgreSQL not available");
      seedDatabase(pg.url());

      System.out.println("\n=== Larajava PostgreSQL 18 Benchmark: JDBC (HikariCP) vs Vert.x 5 PG Client ===");
      System.out.println("Pool size: 10 | Statement cache: 256 | Vert.x PG pipelining: 256\n");

      runSuite("JDBC (HikariCP)", pg.url(), false);
      runSuite("Vert.x 5 PG", pg.url(), true);
    }
  }

  private static void seedDatabase(String url) throws Exception {
    Env env = Env.of(Map.of("APP_ENV", "testing", "DATABASE_URL", url));
    try (Application app = Application.configure(env)
        .withClock(InstantSource.fixed(Instant.parse("2026-12-12T10:30:00Z")))
        .withServices(Database.KEY, Database::boot)
        .build()) {
      app.call(() -> {
        Schema.dropAllTables();
        Schema.create("pg_users", table -> {
          table.id();
          table.string("name");
          table.string("email").unique();
          table.timestamps();
        });
        Schema.create("pg_articles", table -> {
          table.id();
          table.foreignId("pg_user_id").constrained("pg_users").cascadeOnDelete();
          table.string("title");
          table.text("body");
          table.timestamp("published_at").nullable();
          table.timestamps();
        });
        DB.transaction(() -> {
          for (int u = 1; u <= 20; u++) {
            PgUser user = Models.create(PgUser.class, Values.of(
                PgUser_.NAME, "User " + u,
                PgUser_.EMAIL, "user" + u + "@example.com"));
            for (int a = 1; a <= 10; a++) {
              Models.create(PgArticle.class, Values.of(
                  PgArticle_.PG_USER_ID, user.id(),
                  PgArticle_.TITLE, "Article " + u + "-" + a,
                  PgArticle_.BODY, "Body content for article " + u + "-" + a,
                  PgArticle_.PUBLISHED_AT, Instant.parse("2026-12-12T10:30:00Z")));
            }
          }
        });
        return null;
      });
    }
  }

  private static void runSuite(String label, String url, boolean useVertx) throws Exception {
    Env env = Env.of(Map.of(
        "APP_ENV", "testing",
        "DATABASE_URL", url,
        "DB_MAX_CONNECTIONS", "10",
        "DB_STATEMENT_CACHE_SIZE", "256"));
    try (Application app = Application.configure(env)
        .withClock(InstantSource.fixed(Instant.parse("2026-12-12T10:30:00Z")))
        .withServices(Database.KEY, useVertx ? VertxDatabase::boot : Database::boot)
        .build()) {
      app.call(() -> {
        System.out.println("--- " + label + " ---");

        // 1. Single-thread point lookup (warmup 1000, measure 5000)
        benchSingle("1T Models.find(PgUser)", 1_000, 5_000,
            i -> Models.find(PgUser.class, (long) ((i % 20) + 1)));

        // 2. Single-thread 100-row model scan (warmup 200, measure 1000)
        benchSingle("1T Models.query(100 rows)", 200, 1_000,
            i -> Models.query(PgArticle.class).orderBy(PgArticle_.id.asc()).limit(100).get());

        // 3. 64 concurrent virtual threads point lookup (pool=10, 64 * 250 = 16,000 queries)
        benchConcurrent("64 VT Models.find(PgUser)", 64, 50, 250,
            i -> Models.find(PgUser.class, (long) ((i % 20) + 1)));

        // 4. 64 concurrent virtual threads eager-load (pool=10, 64 * 100 = 6,400 requests = 12,800 queries)
        benchConcurrent("64 VT Models + with(articles)", 64, 20, 100,
            i -> Models.query(PgUser.class).where(PgUser_.id.eq((long) ((i % 20) + 1))).with("pgArticles").first());

        // 5. 16 concurrent virtual threads transactional write (pool=10, 16 * 100 = 1,600 tx)
        AtomicInteger seq = new AtomicInteger();
        benchConcurrent("16 VT tx(update)", 16, 20, 100, i -> {
          int n = seq.incrementAndGet();
          DB.transaction(() -> DB.exec(
              "update pg_users set name = ? where id = ?",
              "User " + ((n % 20) + 1),
              (long) ((n % 20) + 1)));
          return n;
        });

        System.out.println();
        return null;
      });
    }
  }

  private static void benchSingle(String name, int warmup, int iterations, BenchOp op) throws Exception {
    for (int i = 0; i < warmup; i++) {
      op.run(i);
    }
    long[] latencies = new long[iterations];
    long tid = Thread.currentThread().threadId();
    long allocBefore = THREAD_MX.getThreadAllocatedBytes(tid);
    long started = System.nanoTime();
    for (int i = 0; i < iterations; i++) {
      long t0 = System.nanoTime();
      op.run(i);
      latencies[i] = System.nanoTime() - t0;
    }
    long elapsed = System.nanoTime() - started;
    long allocAfter = THREAD_MX.getThreadAllocatedBytes(tid);

    Arrays.sort(latencies);
    double opsPerSec = iterations / (elapsed / 1_000_000_000.0);
    long bytesPerOp = Math.max(0L, (allocAfter - allocBefore) / iterations);
    printRow(name, opsPerSec, latencies, bytesPerOp);
  }

  private static void benchConcurrent(
      String name, int workers, int warmupPerWorker, int itersPerWorker, BenchOp op)
      throws Exception {
    runWorkers(workers, warmupPerWorker, op);
    long[][] perWorker = new long[workers][itersPerWorker];
    long started = System.nanoTime();
    List<Callable<Void>> tasks = new ArrayList<>(workers);
    for (int w = 0; w < workers; w++) {
      int workerId = w;
      tasks.add(() -> {
        long[] lats = perWorker[workerId];
        for (int i = 0; i < itersPerWorker; i++) {
          long t0 = System.nanoTime();
          op.run(workerId * itersPerWorker + i);
          lats[i] = System.nanoTime() - t0;
        }
        return null;
      });
    }
    Tasks.all(tasks);
    long elapsed = System.nanoTime() - started;

    int total = workers * itersPerWorker;
    long[] all = new long[total];
    int pos = 0;
    for (int w = 0; w < workers; w++) {
      System.arraycopy(perWorker[w], 0, all, pos, itersPerWorker);
      pos += itersPerWorker;
    }
    Arrays.sort(all);
    double opsPerSec = total / (elapsed / 1_000_000_000.0);
    printRow(name, opsPerSec, all, -1);
  }

  private static void runWorkers(int workers, int itersPerWorker, BenchOp op) throws Exception {
    List<Callable<Void>> tasks = new ArrayList<>(workers);
    for (int w = 0; w < workers; w++) {
      int workerId = w;
      tasks.add(() -> {
        for (int i = 0; i < itersPerWorker; i++) {
          op.run(workerId * itersPerWorker + i);
        }
        return null;
      });
    }
    Tasks.all(tasks);
  }

  private static void printRow(String name, double opsPerSec, long[] sortedNanos, long bytesPerOp) {
    long p50 = sortedNanos[(int) (sortedNanos.length * 0.50)] / 1_000;
    long p95 = sortedNanos[(int) (sortedNanos.length * 0.95)] / 1_000;
    long p99 = sortedNanos[(int) (sortedNanos.length * 0.99)] / 1_000;
    StringBuilder line = new StringBuilder();
    line.append("  ").append(name);
    while (line.length() < 34) {
      line.append(' ');
    }
    line.append((long) opsPerSec).append(" ops/s")
        .append(" | p50=").append(p50).append("us")
        .append(" p95=").append(p95).append("us")
        .append(" p99=").append(p99).append("us");
    if (bytesPerOp >= 0) {
      line.append(" | caller alloc=").append(bytesPerOp).append(" B/op");
    }
    System.out.println(line);
  }
}
