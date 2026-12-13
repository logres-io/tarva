package dev.seroni.database.sql;

import dev.seroni.database.model.LedgerAccount;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

@SqlQueries(schema = "sql/accounts_schema.sql")
public interface AccountSqlQueries {

  @SqlFile("sql/find_rich_accounts.sql")
  List<AccountSummary> findRichAccounts(long minBalance);

  @Sql("""
      -- Ignores :commented_param and 'literal:param'
      SELECT a.id, a.owner AS owner_name, a.balance AS total_balance, NULL AS last_memo
      FROM ledger_accounts a
      WHERE a.id IN (:ids)
        AND a.owner != 'skip:this'
      ORDER BY a.id ASC
      """)
  List<AccountSummary> findByIds(List<Long> ids);

  @Sql("""
      SELECT a.id, a.owner AS owner_name, a.balance AS total_balance, NULL AS last_memo
      FROM ledger_accounts a
      WHERE a.owner = :term OR a.owner LIKE :term
      """)
  Optional<AccountSummary> findOptionalByOwner(String term);

  @Sql("""
      SELECT a.id, a.owner AS owner_name, a.balance AS total_balance, NULL AS last_memo
      FROM ledger_accounts a
      WHERE a.id = :id
      """)
  AccountSummary findRequiredById(long id);

  @Sql("""
      SELECT a.id, a.owner AS owner_name, a.balance AS total_balance, NULL AS last_memo
      FROM ledger_accounts a
      WHERE a.id = :id
      """)
  @Nullable AccountSummary findNullableById(long id);

  @Sql("SELECT id, owner, balance, version FROM ledger_accounts WHERE balance >= :min ORDER BY id ASC")
  List<LedgerAccount> findModelAccounts(long min);

  @Sql("SELECT owner FROM ledger_accounts ORDER BY owner ASC")
  Stream<String> streamOwners();

  @Sql("SELECT COUNT(*) FROM ledger_accounts WHERE balance >= :min")
  long countRich(long min);

  @Sql("UPDATE ledger_accounts SET balance = balance + :delta, version = version + 1 WHERE id = :id")
  int credit(long id, long delta);

  @Sql("DELETE FROM ledger_accounts WHERE balance < :threshold")
  long purgeBelow(long threshold);

  @Sql("INSERT INTO ledger_entries (account_id, amount, memo) VALUES (:accountId, :amount, :memo)")
  void recordEntry(long accountId, long amount, String memo);
}
