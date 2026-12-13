package dev.seroni.database.model;

import dev.seroni.ValueBased;
import dev.seroni.crypt.Encrypted;
import dev.seroni.hash.PasswordHash;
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
