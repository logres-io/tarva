package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.time.LocalDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// An API token: a UUID key, a table of its own name, and the less common column types.
@ValueBased
@Model(table = "personal_access_tokens")
public record ApiToken(
    UUID id,
    long userId,
    String name,
    byte[] secret,
    @Nullable TokenScope scope,
    int uses,
    double weight,
    @Nullable Integer rateLimit,
    @Nullable Long lastIp,
    @Nullable Boolean revoked,
    @Nullable LocalDateTime expiresAt,
    @Nullable UUID replacedBy,
    byte @Nullable [] fingerprint,
    @BelongsTo @Nullable User user) {}
