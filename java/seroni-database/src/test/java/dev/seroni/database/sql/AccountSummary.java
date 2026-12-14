package dev.seroni.database.sql;

import dev.seroni.database.Column;
import org.jspecify.annotations.Nullable;

public record AccountSummary(
    long id,
    String ownerName,
    @Column("total_balance") long balance,
    @Nullable String lastMemo) {}
