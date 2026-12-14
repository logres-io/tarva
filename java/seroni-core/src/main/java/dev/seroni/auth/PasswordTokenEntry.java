package dev.seroni.auth;

import dev.seroni.ValueBased;
import java.time.Instant;

/// A stored password-reset token hash and its creation timestamp.
@ValueBased
public record PasswordTokenEntry(String tokenHash, Instant createdAt) {}
