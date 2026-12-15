package dev.tarva.database.model;

@Model(table = "ledger_accounts")
public record LedgerAccount(
    long id,
    String owner,
    long balance,
    @Version long version) {}
