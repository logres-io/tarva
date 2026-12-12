package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class IdentifiersTest {

  @Test
  void quotesPlainAndQualifiedNamesPerDialect() {
    assertThat(Identifiers.quote(Dialect.SQLITE, "posts")).isEqualTo("\"posts\"");
    assertThat(Identifiers.quote(Dialect.POSTGRES, "posts.user_id")).isEqualTo("\"posts\".\"user_id\"");
    assertThat(Identifiers.quote(Dialect.MYSQL, "posts.user_id")).isEqualTo("`posts`.`user_id`");
    assertThat(Identifiers.quote(Dialect.MARIADB, "_x9")).isEqualTo("`_x9`");
  }

  @Test
  void refusesAnythingThatIsNotAPlainIdentifier() {
    for (String bad : new String[] {
        "", "1abc", "a-b", "a b", "a.b.c", ".a", "a.", "a\"b", "a;drop table x", "*", "a`b", "é"}) {
      assertThat(Identifiers.isValid(bad)).as(bad).isFalse();
      assertThatThrownBy(() -> Identifiers.quote(Dialect.SQLITE, bad))
          .as(bad)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(Identifiers.check("users.email")).isEqualTo("users.email");
  }
}
