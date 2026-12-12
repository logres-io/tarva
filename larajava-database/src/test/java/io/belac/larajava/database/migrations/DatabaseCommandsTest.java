package io.belac.larajava.database.migrations;

import static io.belac.larajava.database.migrations.TestMigrations.create;
import static io.belac.larajava.database.migrations.TestMigrations.failing;
import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.console.Console;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.schema.Schema;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DatabaseCommandsTest {

  private static final List<Migration> MIGRATIONS =
      List.of(create("2026_01_a", "as"), create("2026_02_b", "bs"));

  private TestDatabase test;

  @AfterEach
  void close() {
    test.close();
  }

  private Console console(String environment, List<Migration> migrations) {
    test = environment.isEmpty() ? TestDatabase.open()
        : TestDatabase.open(Map.of("APP_ENV", environment));
    return DatabaseCommands.register(Console.of(test.app()), () -> migrations);
  }

  private List<String> tables() throws Exception {
    return test.call(Schema::tables);
  }

  /// Runs a command, returning its exit code and what it printed on stdout and stderr.
  private static String[] run(Console console, int[] code, String... args) {
    PrintStream out = System.out;
    PrintStream err = System.err;
    ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
    System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
    try {
      code[0] = console.run(args);
    } finally {
      System.setOut(out);
      System.setErr(err);
    }
    return new String[] {stdout.toString(StandardCharsets.UTF_8),
        stderr.toString(StandardCharsets.UTF_8)};
  }

  @Test
  void migrateRunsThePendingMigrations() throws Exception {
    Console console = console("local", MIGRATIONS);
    int[] code = new int[1];
    String[] output = run(console, code, "migrate");
    assertThat(code[0]).isZero();
    assertThat(output[0]).contains("Migrated: 2026_01_a").contains("Migrated: 2026_02_b");
    assertThat(tables()).containsExactly("as", "bs", "migrations");
    output = run(console, code, "migrate");
    assertThat(code[0]).isZero();
    assertThat(output[0]).contains("Nothing to migrate.");
  }

  @Test
  void migrateStatusListsEachMigration() throws Exception {
    Console console = console("local", MIGRATIONS);
    int[] code = new int[1];
    run(console, code, "migrate");
    String[] output = run(console, code, "migrate:status");
    assertThat(code[0]).isZero();
    assertThat(output[0].lines().toList()).containsSubsequence(
        "MIGRATION  BATCH  STATUS",
        "2026_01_a  1      ran",
        "2026_02_b  1      ran");
  }

  @Test
  void migrateStatusNeedsNoForceInProduction() throws Exception {
    Console console = console("", MIGRATIONS);
    int[] code = new int[1];
    String[] output = run(console, code, "migrate:status");
    assertThat(code[0]).isZero();
    assertThat(output[0]).contains("2026_01_a").contains("pending");
  }

  @Test
  void migrateFreshDropsEverythingThenMigrates() throws Exception {
    Console console = console("local", MIGRATIONS);
    int[] code = new int[1];
    run(console, code, "migrate");
    test.unprepared("create table stray (id integer primary key)");
    String[] output = run(console, code, "migrate:fresh");
    assertThat(code[0]).isZero();
    assertThat(output[0]).contains("Dropped all tables.").contains("Migrated: 2026_02_b");
    assertThat(tables()).containsExactly("as", "bs", "migrations");
  }

  @Test
  void migrateRefusesInProductionWithoutForce() throws Exception {
    Console console = console("production", MIGRATIONS);
    int[] code = new int[1];
    String[] output = run(console, code, "migrate");
    assertThat(code[0]).isEqualTo(1);
    assertThat(output[1]).contains("Refusing to run migrate in production").contains("--force");
    assertThat(tables()).isEmpty();
    run(console, code, "migrate", "--force");
    assertThat(code[0]).isZero();
    assertThat(tables()).containsExactly("as", "bs", "migrations");
  }

  @Test
  void anUnsetEnvironmentCountsAsProduction() throws Exception {
    Console console = console("", MIGRATIONS);
    int[] code = new int[1];
    run(console, code, "migrate");
    assertThat(code[0]).isEqualTo(1);
    assertThat(tables()).isEmpty();
  }

  @Test
  void migrateFreshRefusesInProductionWithoutForce() throws Exception {
    Console console = console("production", MIGRATIONS);
    int[] code = new int[1];
    run(console, code, "migrate", "--force");
    String[] output = run(console, code, "migrate:fresh");
    assertThat(code[0]).isEqualTo(1);
    assertThat(output[1]).contains("Refusing to run migrate:fresh in production");
    test.unprepared("create table stray (id integer primary key)");
    run(console, code, "migrate:fresh");
    assertThat(tables()).contains("stray");
    run(console, code, "migrate:fresh", "--force");
    assertThat(code[0]).isZero();
    assertThat(tables()).containsExactly("as", "bs", "migrations");
  }

  @Test
  void aFailingMigrationExitsNonZeroAndSaysWhy() throws Exception {
    Console console = console("local", List.of(create("2026_01_a", "as"),
        failing("2026_02_b", "bs")));
    int[] code = new int[1];
    String[] output = run(console, code, "migrate");
    assertThat(code[0]).isEqualTo(1);
    assertThat(output[1]).contains("Migration failed: boom in 2026_02_b");
    assertThat(tables()).containsExactly("as", "migrations");
  }
}
