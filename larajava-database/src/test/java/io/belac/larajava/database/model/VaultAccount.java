package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import io.belac.larajava.crypt.Encrypted;
import io.belac.larajava.hash.PasswordHash;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@ValueBased
@Model
public record VaultAccount(
    long id,
    String email,
    String displayName,
    long score,
    long threshold,
    @Nullable String note,
    @Nullable Instant expiresAt,
    Encrypted<String> apiToken,
    @Nullable Encrypted<SecretSettings> settings,
    PasswordHash password,
    Instant createdAt,
    Instant updatedAt) {}
