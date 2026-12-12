package io.belac.larajava.database.vertx;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record PgTypedRow(
    long id,
    int countVal,
    double ratioVal,
    BigDecimal amountVal,
    boolean activeVal,
    String labelVal,
    Instant createdAt,
    LocalDate birthDate,
    LocalDateTime localTs,
    LocalTime alarmTime,
    UUID externalId,
    byte[] payload,
    PgStatus status,
    @Nullable String note) {}
