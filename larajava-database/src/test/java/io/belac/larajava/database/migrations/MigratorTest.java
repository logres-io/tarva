package io.belac.larajava.database.migrations;

import static io.belac.larajava.database.migrations.TestMigrations.create;
import static io.belac.larajava.database.migrations.TestMigrations.failing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.schema.Schema;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MigratorTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
  }

  @AfterEach
  void close() {
    test.close();
  }

  private Migrator migrator(Migration... migrations) {
    return new Migrator(test.db(), List.of(migrations));
  }

  private List<String> migrate(Migrator migrator) throws Exception {
    return test.call(migrator::migrate);
  }

  private List<String> recorded() {
    return test.db().select(String.class, "select migration from migrations order by id");
  }

  @Test
  void runsPendingMigrationsInNameOrderAsOneBatch() throws Exception {
    Migrator migrator = migrator(create("2026_02_b", "bs"), create("2026_01_a", "as"),
        create("2026_03_c", "cs"));
    assertThat(migrate(migrator)).containsExactly("2026_01_a", "2026_02_b", "2026_03_c");
    assertThat(recorded()).containsExactly("2026_01_a", "2026_02_b", "2026_03_c");
    assertThat(test.db().select(Integer.class, "select batch from migrations"))
        .containsOnly(1);
    assertThat(test.db().select(String.class, "select name from sqlite_master"
        + " where type = 'table' and name in ('as', 'bs', 'cs') order by name"))
        .containsExactly("as", "bs", "cs");
  }

  @Test
  void aSecondRunDoesNothingAndANewMigrationGetsTheNextBatch() throws Exception {
    Migration first = create("2026_01_a", "as");
    assertThat(migrate(migrator(first))).containsExactly("2026_01_a");
    assertThat(migrate(migrator(first))).isEmpty();
    assertThat(migrate(migrator(first, create("2026_02_b", "bs")))).containsExactly("2026_02_b");
    List<Row> rows = test.db().select(Row.class,
        "select migration, batch from migrations order by id");
    assertThat(rows).extracting(r -> r.string("migration") + ":" + r.intValue("batch"))
        .containsExactly("2026_01_a:1", "2026_02_b:2");
  }

  @Test
  void theMigrationsTableIsCreatedOnFirstUse() throws Exception {
    assertThat(test.call(() -> Schema.hasTable("migrations"))).isFalse();
    migrate(migrator());
    assertThat(test.call(() -> Schema.columns("migrations")).stream().map(c -> c.name()))
        .containsExactly("id", "migration", "batch");
  }

  @Test
  void aFailingMigrationRollsBackItselfButKeepsEarlierOnes() throws Exception {
    Migrator migrator = migrator(create("2026_01_a", "as"), failing("2026_02_b", "bs"),
        create("2026_03_c", "cs"));
    assertThatThrownBy(() -> migrate(migrator))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("boom in 2026_02_b");
    assertThat(recorded()).containsExactly("2026_01_a");
    assertThat(test.call(Schema::tables)).containsExactly("as", "migrations");
  }

  @Test
  void aFailedRunCanBeRetriedOnceFixed() throws Exception {
    assertThatThrownBy(() -> migrate(migrator(create("2026_01_a", "as"),
        failing("2026_02_b", "bs")))).isInstanceOf(IllegalStateException.class);
    assertThat(migrate(migrator(create("2026_01_a", "as"), create("2026_02_b", "bs"))))
        .containsExactly("2026_02_b");
    assertThat(test.db().select(Integer.class, "select batch from migrations order by id"))
        .containsExactly(1, 2);
  }

  @Test
  void refusesDuplicateNamesBeforeRunningAnything() throws Exception {
    Migrator migrator = migrator(create("2026_01_a", "as"), create("2026_01_a", "bs"));
    assertThatThrownBy(() -> migrate(migrator))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("2026_01_a");
    assertThatThrownBy(migrator::status).isInstanceOf(IllegalStateException.class);
    assertThat(test.call(Schema::tables)).isEmpty();
  }

  @Test
  void aNonTransactionalMigrationKeepsWhatItDidWhenItFails() throws Exception {
    Migration loose = failing("2026_01_a", "as").withoutTransaction();
    assertThat(loose.transactional()).isFalse();
    assertThatThrownBy(() -> migrate(migrator(loose))).isInstanceOf(IllegalStateException.class);
    assertThat(test.call(Schema::tables)).containsExactly("as", "migrations");
    assertThat(recorded()).isEmpty();
  }

  @Test
  void aNonTransactionalMigrationIsRecordedAfterItRuns() throws Exception {
    Migration loose = create("2026_01_a", "as").withoutTransaction();
    assertThat(migrate(migrator(loose))).containsExactly("2026_01_a");
    assertThat(recorded()).containsExactly("2026_01_a");
  }

  @Test
  void aMigrationRunsInsideItsTransaction() throws Exception {
    boolean[] inside = new boolean[1];
    Migration probe = Migration.of("2026_01_a", () -> inside[0] = DB.inTransaction());
    migrate(migrator(probe));
    assertThat(inside[0]).isTrue();
  }

  @Test
  void statusSaysWhereEachMigrationStands() throws Exception {
    migrate(migrator(create("2026_01_a", "as"), create("2026_03_c", "cs"),
        create("2026_09_gone", "gones")));
    List<MigrationStatus> status = migrator(create("2026_01_a", "as"), create("2026_02_b", "bs"),
        create("2026_03_c", "cs"), create("2026_04_d", "ds")).status();
    assertThat(status).containsExactly(
        new MigrationStatus("2026_01_a", 1, MigrationState.RAN),
        new MigrationStatus("2026_02_b", null, MigrationState.PENDING_OUT_OF_ORDER),
        new MigrationStatus("2026_03_c", 1, MigrationState.RAN),
        new MigrationStatus("2026_04_d", null, MigrationState.PENDING_OUT_OF_ORDER),
        new MigrationStatus("2026_09_gone", 1, MigrationState.RAN_NOT_REGISTERED));
    assertThat(MigrationState.values()).extracting(MigrationState::label).containsExactly(
        "ran", "pending", "pending, out of order", "ran, not registered");
  }

  @Test
  void statusOfAnUntouchedDatabaseIsAllPendingAndCreatesNothing() throws Exception {
    List<MigrationStatus> status = migrator(create("2026_01_a", "as")).status();
    assertThat(status).containsExactly(new MigrationStatus("2026_01_a", null,
        MigrationState.PENDING));
    assertThat(test.call(Schema::tables)).isEmpty();
  }

  @Test
  void aPendingMigrationAfterTheLatestIsSimplyPending() throws Exception {
    migrate(migrator(create("2026_01_a", "as")));
    assertThat(migrator(create("2026_01_a", "as"), create("2026_02_b", "bs")).status())
        .extracting(MigrationStatus::state)
        .containsExactly(MigrationState.RAN, MigrationState.PENDING);
  }

  @Test
  void freshDropsEveryTableThenMigratesAsBatchOne() throws Exception {
    Migrator migrator = migrator(create("2026_01_a", "as"), create("2026_02_b", "bs"));
    migrate(migrator);
    test.unprepared("create table stray (id integer primary key)");
    migrate(migrator(create("2026_01_a", "as"), create("2026_02_b", "bs"),
        create("2026_03_c", "cs")));
    assertThat(test.call(migrator::fresh)).containsExactly("2026_01_a", "2026_02_b");
    assertThat(test.call(Schema::tables)).containsExactly("as", "bs", "migrations");
    assertThat(test.db().select(Integer.class, "select batch from migrations"))
        .containsExactly(1, 1);
  }

  @Test
  void freshDropsTablesThatPointAtEachOther() throws Exception {
    Migration users = create("2026_01_a", "users");
    Migration posts = Migration.of("2026_02_b", () -> Schema.create("posts", t -> {
      t.id();
      t.foreignId("user_id").constrained();
    }));
    Migrator migrator = migrator(users, posts);
    migrate(migrator);
    test.db().exec("insert into users default values");
    test.db().exec("insert into posts (user_id) values (1)");
    assertThat(test.call(migrator::fresh)).containsExactly("2026_01_a", "2026_02_b");
    assertThat(test.db().selectOne(Long.class, "select count(*) from posts")).isZero();
  }

  @Test
  void freshRefusesDuplicateNamesBeforeDroppingAnything() throws Exception {
    migrate(migrator(create("2026_01_a", "as")));
    Migrator duplicate = migrator(create("x", "xs"), create("x", "ys"));
    assertThatThrownBy(() -> test.call(duplicate::fresh))
        .isInstanceOf(IllegalStateException.class);
    assertThat(test.call(Schema::tables)).containsExactly("as", "migrations");
  }
}
