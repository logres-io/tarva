package io.belac.larajava.database.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Dialect;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/// The DDL each dialect gets. Only SQLite can run here, so the others are checked as text.
class GrammarTest {

  private static List<String> create(Dialect dialect, Consumer<Blueprint> definition) {
    Blueprint table = new Blueprint("users");
    definition.accept(table);
    return new Grammar(dialect).create(table);
  }

  private static List<String> alter(Dialect dialect, Consumer<Blueprint> definition) {
    Blueprint table = new Blueprint("users");
    definition.accept(table);
    return new Grammar(dialect).alter(table);
  }

  private static void account(Blueprint t) {
    t.id();
    t.string("name");
    t.string("email").unique();
    t.timestamps();
  }

  @Test
  void createsATableOnPostgres() {
    assertThat(create(Dialect.POSTGRES, GrammarTest::account)).containsExactly(
        "create table \"users\" (\"id\" bigserial primary key, \"name\" varchar(255) not null,"
            + " \"email\" varchar(255) not null, \"created_at\" timestamp null,"
            + " \"updated_at\" timestamp null)",
        "create unique index \"users_email_unique\" on \"users\" (\"email\")");
  }

  @Test
  void createsATableOnMysql() {
    assertThat(create(Dialect.MYSQL, GrammarTest::account)).containsExactly(
        "create table `users` (`id` bigint unsigned auto_increment primary key,"
            + " `name` varchar(255) not null, `email` varchar(255) not null,"
            + " `created_at` datetime(6) null, `updated_at` datetime(6) null)",
        "create unique index `users_email_unique` on `users` (`email`)");
  }

  @Test
  void createsATableOnSqlite() {
    assertThat(create(Dialect.SQLITE, GrammarTest::account)).containsExactly(
        "create table \"users\" (\"id\" integer primary key autoincrement,"
            + " \"name\" varchar(255) not null, \"email\" varchar(255) not null,"
            + " \"created_at\" datetime null, \"updated_at\" datetime null)",
        "create unique index \"users_email_unique\" on \"users\" (\"email\")");
  }

  @Test
  void mariadbIsMysql() {
    assertThat(create(Dialect.MARIADB, GrammarTest::account))
        .isEqualTo(create(Dialect.MYSQL, GrammarTest::account));
  }

  private static void types(Blueprint t) {
    t.increments("a");
    t.integer("b");
    t.bigInteger("c");
    t.smallInteger("d");
    t.tinyInteger("e");
    t.floatColumn("f");
    t.doubleColumn("g");
    t.decimal("h", 10, 2);
    t.bool("i");
    t.string("j").length(40);
    t.charColumn("k");
    t.text("l");
    t.mediumText("m");
    t.longText("n");
    t.json("o");
    t.jsonb("p");
    t.date("q");
    t.time("r");
    t.dateTime("s");
    t.timestamp("t");
    t.binary("u");
    t.uuid("v");
    t.ulid("w");
    t.foreignId("x");
  }

  @Test
  void mapsEveryTypeOnPostgres() {
    assertThat(create(Dialect.POSTGRES, GrammarTest::types).get(0)).isEqualTo(
        "create table \"users\" (\"a\" serial primary key, \"b\" integer not null,"
            + " \"c\" bigint not null, \"d\" smallint not null, \"e\" smallint not null,"
            + " \"f\" real not null, \"g\" double precision not null,"
            + " \"h\" decimal(10,2) not null, \"i\" boolean not null,"
            + " \"j\" varchar(40) not null, \"k\" char(255) not null, \"l\" text not null,"
            + " \"m\" text not null, \"n\" text not null, \"o\" json not null,"
            + " \"p\" jsonb not null, \"q\" date not null, \"r\" time not null,"
            + " \"s\" timestamp not null, \"t\" timestamp not null, \"u\" bytea not null,"
            + " \"v\" uuid not null, \"w\" char(26) not null, \"x\" bigint not null)");
  }

  @Test
  void mapsEveryTypeOnMysql() {
    assertThat(create(Dialect.MYSQL, GrammarTest::types).get(0)).isEqualTo(
        "create table `users` (`a` int unsigned auto_increment primary key,"
            + " `b` int not null, `c` bigint not null, `d` smallint not null,"
            + " `e` tinyint not null, `f` float not null, `g` double not null,"
            + " `h` decimal(10,2) not null, `i` tinyint(1) not null, `j` varchar(40) not null,"
            + " `k` char(255) not null, `l` text not null, `m` mediumtext not null,"
            + " `n` longtext not null, `o` json not null, `p` json not null,"
            + " `q` date not null, `r` time not null, `s` datetime(6) not null,"
            + " `t` datetime(6) not null, `u` blob not null, `v` char(36) not null,"
            + " `w` char(26) not null, `x` bigint unsigned not null)");
  }

  @Test
  void mapsEveryTypeOnSqlite() {
    assertThat(create(Dialect.SQLITE, GrammarTest::types).get(0)).isEqualTo(
        "create table \"users\" (\"a\" integer primary key autoincrement,"
            + " \"b\" integer not null, \"c\" integer not null, \"d\" integer not null,"
            + " \"e\" integer not null, \"f\" float not null, \"g\" double not null,"
            + " \"h\" numeric not null, \"i\" integer not null, \"j\" varchar(40) not null,"
            + " \"k\" char(255) not null, \"l\" text not null, \"m\" text not null,"
            + " \"n\" text not null, \"o\" text not null, \"p\" text not null,"
            + " \"q\" date not null, \"r\" time not null, \"s\" datetime not null,"
            + " \"t\" datetime not null, \"u\" blob not null, \"v\" char(36) not null,"
            + " \"w\" char(26) not null, \"x\" integer not null)");
  }

  private static void modifiers(Blueprint t) {
    t.string("a").nullable().defaultValue("it's");
    t.integer("b").defaultValue(7).unsigned().comment("the b");
    t.bool("c").defaultValue(true);
    t.timestamp("d").useCurrent();
    t.string("e").defaultValue(DB.raw("lower('X')"));
    t.decimal("f", 5, 1).defaultValue(1.5);
    t.string("g").defaultValue("back\\slash");
  }

  @Test
  void writesModifiersOnPostgres() {
    assertThat(create(Dialect.POSTGRES, GrammarTest::modifiers)).containsExactly(
        "create table \"users\" (\"a\" varchar(255) null default 'it''s',"
            + " \"b\" integer not null default 7, \"c\" boolean not null default true,"
            + " \"d\" timestamp not null default current_timestamp,"
            + " \"e\" varchar(255) not null default lower('X'),"
            + " \"f\" decimal(5,1) not null default 1.5,"
            + " \"g\" varchar(255) not null default 'back\\slash')",
        "comment on column \"users\".\"b\" is 'the b'");
  }

  @Test
  void writesModifiersOnMysqlEscapingBackslashes() {
    assertThat(create(Dialect.MYSQL, GrammarTest::modifiers)).containsExactly(
        "create table `users` (`a` varchar(255) null default 'it''s',"
            + " `b` int unsigned not null default 7 comment 'the b',"
            + " `c` tinyint(1) not null default 1,"
            + " `d` datetime(6) not null default current_timestamp(6),"
            + " `e` varchar(255) not null default lower('X'),"
            + " `f` decimal(5,1) not null default 1.5,"
            + " `g` varchar(255) not null default 'back\\\\slash')");
  }

  @Test
  void writesModifiersOnSqliteIgnoringUnsignedAndComments() {
    assertThat(create(Dialect.SQLITE, GrammarTest::modifiers)).containsExactly(
        "create table \"users\" (\"a\" varchar(255) null default 'it''s',"
            + " \"b\" integer not null default 7, \"c\" integer not null default 1,"
            + " \"d\" datetime not null default current_timestamp,"
            + " \"e\" varchar(255) not null default (lower('X')),"
            + " \"f\" numeric not null default 1.5,"
            + " \"g\" varchar(255) not null default 'back\\slash')");
  }

  @Test
  void enumerationsAreNativeOnMysqlAndCheckedElsewhere() {
    Consumer<Blueprint> status = t -> t.enumeration("status", "draft", "it's");
    assertThat(create(Dialect.MYSQL, status).get(0))
        .isEqualTo("create table `users` (`status` enum('draft', 'it''s') not null)");
    assertThat(create(Dialect.POSTGRES, status).get(0)).isEqualTo(
        "create table \"users\" (\"status\" varchar(255) check (\"status\" in ('draft', 'it''s'))"
            + " not null)");
    assertThat(create(Dialect.SQLITE, status).get(0)).isEqualTo(
        "create table \"users\" (\"status\" text check (\"status\" in ('draft', 'it''s'))"
            + " not null)");
  }

  @Test
  void helperColumnsAreNullable() {
    Consumer<Blueprint> helpers = t -> {
      t.softDeletes();
      t.rememberToken();
    };
    assertThat(create(Dialect.POSTGRES, helpers).get(0)).isEqualTo(
        "create table \"users\" (\"deleted_at\" timestamp null,"
            + " \"remember_token\" varchar(100) null)");
  }

  private static void posts(Blueprint t) {
    t.id();
    t.foreignId("user_id").constrained().cascadeOnDelete().cascadeOnUpdate();
    t.foreignId("editor_id").nullable().references("people", "uid").nullOnDelete();
    t.integer("team_id");
    t.integer("year");
    t.foreign("team_id", "year").references("teams", "id", "year").restrictOnDelete();
    t.index("team_id", "year");
    t.unique("year").name("one_per_year");
  }

  @Test
  void writesForeignKeysAndIndexesOnEveryDialect() {
    String keys = " constraint \"users_user_id_foreign\" foreign key (\"user_id\") references"
        + " \"users\" (\"id\") on delete cascade on update cascade,"
        + " constraint \"users_editor_id_foreign\" foreign key (\"editor_id\") references"
        + " \"people\" (\"uid\") on delete set null,"
        + " constraint \"users_team_id_year_foreign\" foreign key (\"team_id\", \"year\")"
        + " references \"teams\" (\"id\", \"year\") on delete restrict)";
    assertThat(create(Dialect.POSTGRES, GrammarTest::posts)).containsExactly(
        "create table \"users\" (\"id\" bigserial primary key,"
            + " \"user_id\" bigint not null, \"editor_id\" bigint null,"
            + " \"team_id\" integer not null, \"year\" integer not null," + keys,
        "create index \"users_team_id_year_index\" on \"users\" (\"team_id\", \"year\")",
        "create unique index \"one_per_year\" on \"users\" (\"year\")");
    assertThat(create(Dialect.SQLITE, GrammarTest::posts).get(0)).endsWith(keys);
    assertThat(create(Dialect.MYSQL, GrammarTest::posts).get(0))
        .contains("`user_id` bigint unsigned not null, `editor_id` bigint unsigned null")
        .contains("constraint `users_user_id_foreign` foreign key (`user_id`) references"
            + " `users` (`id`) on delete cascade on update cascade");
  }

  @Test
  void foreignKeyOnAColumnInfersTheTableFromItsName() {
    Blueprint t = new Blueprint("posts");
    t.foreignId("user_id").constrained();
    t.foreignId("category_id").constrained();
    t.foreignId("box_id").constrained();
    t.foreignId("owner").constrained("people");
    assertThat(new Grammar(Dialect.SQLITE).create(t).get(0))
        .contains("references \"users\" (\"id\")")
        .contains("references \"categories\" (\"id\")")
        .contains("references \"boxes\" (\"id\")")
        .contains("references \"people\" (\"id\")");
    assertThatThrownBy(() -> new Blueprint("posts").foreignId("owner").constrained())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("owner");
  }

  @Test
  void primaryKeysAreNamedConstraints() {
    Consumer<Blueprint> pivot = t -> {
      t.integer("a");
      t.integer("b");
      t.primary("a", "b");
    };
    assertThat(create(Dialect.POSTGRES, pivot).get(0)).isEqualTo(
        "create table \"users\" (\"a\" integer not null, \"b\" integer not null,"
            + " constraint \"users_a_b_primary\" primary key (\"a\", \"b\"))");
    assertThatThrownBy(() -> create(Dialect.SQLITE, t -> {
      t.id();
      t.string("code").primary();
    })).isInstanceOf(IllegalStateException.class).hasMessageContaining("more than one primary");
  }

  @Test
  void columnModifiersNameTheirIndexes() {
    Consumer<Blueprint> indexed = t -> {
      t.string("email").unique();
      t.integer("team_id").index();
    };
    assertThat(create(Dialect.MYSQL, indexed)).contains(
        "create unique index `users_email_unique` on `users` (`email`)",
        "create index `users_team_id_index` on `users` (`team_id`)");
  }

  private static void changes(Blueprint t) {
    t.string("nickname").nullable();
    t.renameColumn("name", "full_name");
    t.dropColumn("a", "b");
    t.dropIndex("users_x_index");
    t.dropUnique("users_email_unique");
    t.dropForeign("users_team_id_foreign");
    t.index("nickname");
  }

  @Test
  void altersOnPostgres() {
    assertThat(alter(Dialect.POSTGRES, GrammarTest::changes)).containsExactly(
        "alter table \"users\" add column \"nickname\" varchar(255) null",
        "alter table \"users\" rename column \"name\" to \"full_name\"",
        "alter table \"users\" drop column \"a\"",
        "alter table \"users\" drop column \"b\"",
        "drop index \"users_x_index\"",
        "drop index \"users_email_unique\"",
        "alter table \"users\" drop constraint \"users_team_id_foreign\"",
        "create index \"users_nickname_index\" on \"users\" (\"nickname\")");
  }

  @Test
  void altersOnMysql() {
    assertThat(alter(Dialect.MYSQL, GrammarTest::changes)).containsExactly(
        "alter table `users` add column `nickname` varchar(255) null",
        "alter table `users` rename column `name` to `full_name`",
        "alter table `users` drop column `a`",
        "alter table `users` drop column `b`",
        "alter table `users` drop index `users_x_index`",
        "alter table `users` drop index `users_email_unique`",
        "alter table `users` drop foreign key `users_team_id_foreign`",
        "create index `users_nickname_index` on `users` (`nickname`)");
  }

  @Test
  void altersOnSqliteExceptForeignKeys() {
    assertThatThrownBy(() -> alter(Dialect.SQLITE, GrammarTest::changes))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessageContaining("foreign key users_team_id_foreign");
    assertThat(alter(Dialect.SQLITE, t -> {
      t.dropColumn("a");
      t.dropTimestamps();
      t.dropSoftDeletes();
    })).containsExactly(
        "alter table \"users\" drop column \"a\"",
        "alter table \"users\" drop column \"created_at\"",
        "alter table \"users\" drop column \"updated_at\"",
        "alter table \"users\" drop column \"deleted_at\"");
  }

  @Test
  void addingAForeignKeyToAnExistingTableOnSqliteIsRefused() {
    assertThatThrownBy(() -> alter(Dialect.SQLITE, t -> t.foreignId("team_id").constrained()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessageContaining("adding a foreign key to the existing table users");
    assertThat(alter(Dialect.POSTGRES, t -> t.foreignId("team_id").constrained())).containsExactly(
        "alter table \"users\" add column \"team_id\" bigint not null",
        "alter table \"users\" add constraint \"users_team_id_foreign\" foreign key (\"team_id\")"
            + " references \"teams\" (\"id\")");
  }

  @Test
  void tableOperationsDifferInMysql() {
    Grammar mysql = new Grammar(Dialect.MYSQL);
    Grammar pg = new Grammar(Dialect.POSTGRES);
    assertThat(mysql.rename("a", "b")).isEqualTo("rename table `a` to `b`");
    assertThat(pg.rename("a", "b")).isEqualTo("alter table \"a\" rename to \"b\"");
    assertThat(pg.drop("a")).isEqualTo("drop table \"a\"");
    assertThat(pg.dropIfExists("a")).isEqualTo("drop table if exists \"a\"");
  }

  @Test
  void dropsEverythingWhateverPointsAtWhat() {
    assertThat(new Grammar(Dialect.SQLITE).dropAll(List.of("a", "b"))).containsExactly(
        "pragma defer_foreign_keys = on", "drop table if exists \"a\"",
        "drop table if exists \"b\"");
    assertThat(new Grammar(Dialect.POSTGRES).dropAll(List.of("a"))).containsExactly(
        "drop table if exists \"a\" cascade");
    assertThat(new Grammar(Dialect.MYSQL).dropAll(List.of("a"))).containsExactly(
        "set foreign_key_checks = 0", "drop table if exists `a`");
    assertThat(new Grammar(Dialect.MYSQL).restoreChecks()).isEqualTo("set foreign_key_checks = 1");
    assertThat(new Grammar(Dialect.POSTGRES).restoreChecks()).isNull();
  }

  @Test
  void introspectionUsesTheCatalogOfEachDatabase() {
    assertThat(new Grammar(Dialect.SQLITE).hasTable()).contains("sqlite_master");
    assertThat(new Grammar(Dialect.SQLITE).columns()).contains("pragma_table_info(?)");
    assertThat(new Grammar(Dialect.POSTGRES).tables()).contains("current_schema()");
    assertThat(new Grammar(Dialect.MYSQL).tables()).contains("database()");
    assertThat(new Grammar(Dialect.MARIADB).columns()).contains("information_schema.columns");
  }

  @Test
  void refusesNamesThatAreNotIdentifiers() {
    assertThatThrownBy(() -> new Blueprint("users; drop table x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Blueprint("users").string("a b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Blueprint("users").string("a.b"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("without a dot");
    assertThatThrownBy(() -> new Blueprint("users").index("a\"b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> create(Dialect.SQLITE, t -> t.unique("a").name("x\"; --")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesBadDefaultsAndBadDefinitions() {
    Blueprint t = new Blueprint("users");
    assertThatThrownBy(() -> t.string("a").defaultValue(DB.raw("now(?)", 1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("cannot take arguments");
    assertThatThrownBy(() -> t.string("b").defaultValue(new Object()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> t.doubleColumn("c").defaultValue(Double.NaN))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> t.integer("d").length(3)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> t.string("e").length(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> t.string("a")).isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("twice");
    assertThatThrownBy(() -> t.enumeration("f")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> t.decimal("g", 2, 3)).isInstanceOf(IllegalArgumentException.class);
    t.foreign("a").name("n");
    assertThatThrownBy(() -> new Grammar(Dialect.SQLITE).create(t))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("does not say what it references");
  }
}
