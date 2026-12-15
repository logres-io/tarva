package dev.tarva.database.model;

import dev.tarva.ValueBased;
import dev.tarva.crypt.Encrypted;
import dev.tarva.hash.PasswordHash;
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
