package io.belac.larajava.database.validation;

import static io.belac.larajava.validation.Rule.email;
import static io.belac.larajava.validation.Rule.field;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.validation.FieldRules;
import io.belac.larajava.validation.InputData;
import io.belac.larajava.validation.Rules;
import io.belac.larajava.validation.Validate;
import io.belac.larajava.validation.ValidationException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/// `unique` and `exists` against SQLite: by table and by model, with ignore, where and
/// ignoreCase, and with no query at all when there is nothing to check.
class DatabaseRulesTest {

  private static final Member ADA = new Member(1, "ada@example.com", "Ada", 7L);

  private final TestDatabase db = TestDatabase.open();

  DatabaseRulesTest() {
    db.unprepared("""
        create table members (
          id integer primary key, email text not null, name text not null, team_id integer);
        insert into members (id, email, name, team_id) values
          (1, 'ada@example.com', 'Ada', 7),
          (2, 'bob@example.com', 'Bob', null);
        """);
  }

  @AfterEach
  void close() {
    db.close();
  }

  /// The messages by field; empty when valid.
  private Map<String, List<String>> check(Map<String, ?> input, FieldRules... rules)
      throws Exception {
    return db.call(() -> {
      try {
        ScopedValue.where(DbProbe.RULES, Rules.of(rules))
            .call(() -> Validate.input(InputData.of(input), DbProbe.class));
        return Map.of();
      } catch (ValidationException e) {
        return e.errors().asMap();
      }
    });
  }

  private List<String> checkEmail(String value, UniqueRule rule) throws Exception {
    return check(Map.of(DbProbe_.EMAIL, value), field(DbProbe_.EMAIL, rule))
        .getOrDefault(DbProbe_.EMAIL, List.of());
  }

  @Test
  void uniqueFailsWhenARowHasTheValue() throws Exception {
    UniqueRule rule = DatabaseRules.unique("members", "email");
    assertThat(checkEmail("new@example.com", rule)).isEmpty();
    assertThat(checkEmail("ada@example.com", rule))
        .containsExactly("The email has already been taken.");
  }

  @Test
  void uniqueIgnoresTheRowBeingUpdated() throws Exception {
    assertThat(checkEmail("ada@example.com", DatabaseRules.unique("members", "email").ignore(1L)))
        .isEmpty();
    assertThat(checkEmail("ada@example.com", DatabaseRules.unique("members", "email").ignore(ADA)))
        .isEmpty();
    assertThat(checkEmail("ada@example.com", DatabaseRules.unique("members", "email").ignore(2L)))
        .containsExactly("The email has already been taken.");
    assertThat(checkEmail("ada@example.com",
        DatabaseRules.unique("members", "email").ignore("Ada", "name"))).isEmpty();
  }

  @Test
  void uniqueCountsOnlyRowsMatchingWhere() throws Exception {
    UniqueRule rule = DatabaseRules.unique("members", "email");
    assertThat(checkEmail("ada@example.com", rule.where("team_id", 8))).isEmpty();
    assertThat(checkEmail("ada@example.com", rule.where("team_id", 7)))
        .containsExactly("The email has already been taken.");
    assertThat(checkEmail("bob@example.com", rule.where("team_id", null)))
        .containsExactly("The email has already been taken.");
    assertThat(checkEmail("ada@example.com", rule.where("team_id", null))).isEmpty();
  }

  @Test
  void uniqueCanIgnoreCase() throws Exception {
    UniqueRule rule = DatabaseRules.unique("members", "email");
    assertThat(checkEmail("ADA@example.com", rule)).isEmpty();
    assertThat(checkEmail("ADA@example.com", rule.ignoreCase()))
        .containsExactly("The email has already been taken.");
  }

  @Test
  void existsFailsWhenNoRowHasTheValue() throws Exception {
    FieldRules rules = field(DbProbe_.MEMBER_ID, DatabaseRules.exists("members", "id"));
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 2), rules)).isEmpty();
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 3), rules)).containsExactly(
        Map.entry("member_id", List.of("The selected member id is invalid.")));
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 1),
        field(DbProbe_.MEMBER_ID, DatabaseRules.exists("members", "id").where("team_id", 8))))
        .containsKey("member_id");
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 1),
        field(DbProbe_.MEMBER_ID, DatabaseRules.exists("members", "id").ignore(ADA))))
        .containsKey("member_id");
  }

  @Test
  void modelRulesUseTheModelsTableAndKey() throws Exception {
    assertThat(checkEmail("ada@example.com", ModelRules.unique(Member.class)))
        .containsExactly("The email has already been taken.");
    assertThat(checkEmail("ada@example.com", ModelRules.unique(Member.class).ignore(ADA))).isEmpty();
    assertThat(check(Map.of(DbProbe_.NAME, "Bob"),
        field(DbProbe_.NAME, ModelRules.unique(Member.class, "name"))))
        .containsExactly(Map.entry("name", List.of("The name has already been taken.")));
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 2),
        field(DbProbe_.MEMBER_ID, ModelRules.exists(Member.class)))).isEmpty();
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, 9),
        field(DbProbe_.MEMBER_ID, ModelRules.exists(Member.class))))
        .containsExactly(Map.entry("member_id", List.of("The selected member id is invalid.")));
    assertThat(check(Map.of(DbProbe_.NAME, "Ada"),
        field(DbProbe_.NAME, ModelRules.exists(Member.class, "name")))).isEmpty();
  }

  @Test
  void noQueryRunsForAnAbsentNullOrInvalidField() throws Exception {
    // A query on a table that does not exist would throw.
    ExistsRule broken = DatabaseRules.exists("no_such_table", "id");
    assertThat(check(Map.of(), field(DbProbe_.MEMBER_ID, broken))).isEmpty();
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, ""), field(DbProbe_.MEMBER_ID, broken)))
        .isEmpty();
    assertThat(check(Map.of(DbProbe_.MEMBER_ID, "abc"), field(DbProbe_.MEMBER_ID, broken)))
        .containsExactly(
            Map.entry("member_id", List.of("The member id field must be an integer.")));
    assertThat(check(Map.of(DbProbe_.EMAIL, "nope"),
        field(DbProbe_.EMAIL, email(), DatabaseRules.unique("no_such_table", "email"))))
        .containsExactly(
            Map.entry("email", List.of("The email field must be a valid email address.")));
    assertThatThrownBy(() ->
        check(Map.of(DbProbe_.MEMBER_ID, 1), field(DbProbe_.MEMBER_ID, broken)))
        .hasMessageContaining("no_such_table");
  }

  @Test
  void namesAreValidated() {
    assertThatThrownBy(() -> checkEmail("x@example.com",
        DatabaseRules.unique("members", "email; drop table members")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> checkEmail("x@example.com",
        DatabaseRules.unique("members", "email) or (1").ignoreCase()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theDefaultColumnIsTheFieldsOwnName() {
    assertThat(Lookup.fieldName("email")).isEqualTo("email");
    assertThat(Lookup.fieldName("author.email")).isEqualTo("email");
    assertThat(Lookup.fieldName("tags.0")).isEqualTo("tags");
    assertThat(Lookup.fieldName("items.3.sku")).isEqualTo("sku");
  }
}
