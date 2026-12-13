package dev.seroni.database.model;

@Model(table = "ledger_entries")
public record LedgerEntry(
    long id,
    long accountId,
    long amount,
    String memo) {}
