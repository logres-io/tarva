package dev.seroni.database.sql;

import static dev.seroni.database.testing.DatabaseAssertions.assertQueryCount;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.database.NotFoundException;
import dev.seroni.database.TestDatabase;
import dev.seroni.database.Values;
import dev.seroni.database.model.LedgerAccount;
import dev.seroni.database.model.LedgerAccount_;
import dev.seroni.database.model.Models;
import dev.seroni.database.schema.Schema;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TypedSqlQueriesTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
  }

  @AfterEach
  void close() {
    test.close();
  }

  @Test
  void executesCompileTimeVerifiedSqlAndSqlFileQueriesWithZeroReflectionMappers() throws Exception {
    test.run(() -> {
      Schema.create("ledger_accounts", t -> {
        t.id();
        t.string("owner");
        t.bigInteger("balance");
        t.version();
      });
      Schema.create("ledger_entries", t -> {
        t.id();
        t.bigInteger("account_id");
        t.bigInteger("amount");
        t.string("memo");
      });

      LedgerAccount ada = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Ada", LedgerAccount_.BALANCE, 500L));
      LedgerAccount grace = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Grace", LedgerAccount_.BALANCE, 150L));
      LedgerAccount bob = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Bob", LedgerAccount_.BALANCE, 20L));

      AccountSqlQueries queries = AccountSqlQueries_.current();
      queries.recordEntry(ada.id(), 500L, "seed");

      // @SqlFile query with nullable column, @Column alias, snake_case, and ModelQueryLog integration.
      List<AccountSummary> rich = assertQueryCount(1, () -> queries.findRichAccounts(100L));
      assertThat(rich).containsExactly(
          new AccountSummary(ada.id(), "Ada", 500L, "seed"),
          new AccountSummary(grace.id(), "Grace", 150L, null));

      // IN (:ids) collection expansion + comment/literal colon safety.
      assertThat(queries.findByIds(List.of(ada.id(), bob.id())))
          .extracting(AccountSummary::ownerName)
          .containsExactly("Ada", "Bob");

      // Repeated named parameter (:term bound twice) + Optional return.
      assertThat(queries.findOptionalByOwner("Grace"))
          .isPresent()
          .get()
          .extracting(AccountSummary::balance)
          .isEqualTo(150L);
      assertThat(queries.findOptionalByOwner("Nobody")).isEmpty();

      // Required single row vs @Nullable single row.
      assertThat(queries.findRequiredById(ada.id()).ownerName()).isEqualTo("Ada");
      assertThatThrownBy(() -> queries.findRequiredById(99999L))
          .isInstanceOf(NotFoundException.class);
      assertThat(queries.findNullableById(99999L)).isNull();

      // @Model return type reuses ModelMeta directly.
      assertThat(queries.findModelAccounts(100L))
          .extracting(LedgerAccount::owner)
          .containsExactly("Ada", "Grace");

      // Stream<String> and scalar count.
      assertThat(queries.streamOwners().toList()).containsExactly("Ada", "Bob", "Grace");
      assertThat(queries.countRich(100L)).isEqualTo(2L);

      // Mutations returning int and long.
      assertThat(queries.credit(grace.id(), 100L)).isEqualTo(1);
      assertThat(queries.findRequiredById(grace.id()).balance()).isEqualTo(250L);
      assertThat(queries.purgeBelow(100L)).isEqualTo(1L);
      assertThat(AccountSqlQueries_.of(test.db()).countRich(0L)).isEqualTo(2L);
    });
  }
}
