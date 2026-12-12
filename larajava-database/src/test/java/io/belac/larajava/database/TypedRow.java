package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// One column of every bindable type, read back through a record.
@ValueBased
record TypedRow(
    String text,
    long bigNumber,
    int smallNumber,
    double ratio,
    boolean flag,
    BigDecimal amount,
    Instant at,
    LocalDate day,
    LocalDateTime localAt,
    LocalTime clock,
    UUID uuid,
    byte[] blob,
    Mood mood,
    @Nullable String missing) {}
