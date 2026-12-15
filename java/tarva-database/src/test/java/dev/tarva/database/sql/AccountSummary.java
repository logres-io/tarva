package dev.tarva.database.sql;

import dev.tarva.database.Column;
import org.jspecify.annotations.Nullable;

public record AccountSummary(
    long id,
    String ownerName,
    @Column("total_balance") long balance,
    @Nullable String lastMemo) {}
