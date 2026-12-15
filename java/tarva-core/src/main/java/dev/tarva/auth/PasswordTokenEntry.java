package dev.tarva.auth;

import dev.tarva.ValueBased;
import java.time.Instant;

/// A stored password-reset token hash and its creation timestamp.
@ValueBased
public record PasswordTokenEntry(String tokenHash, Instant createdAt) {}
