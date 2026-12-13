-- Finds accounts whose balance meets or exceeds :minBalance
SELECT
  a.id,
  a.owner AS owner_name,
  a.balance AS total_balance,
  (SELECT MAX(e.memo) FROM ledger_entries e WHERE e.account_id = a.id) AS last_memo
FROM ledger_accounts a
WHERE a.balance >= :minBalance
ORDER BY a.balance DESC
