package dev.seroni.identity;

import dev.seroni.ValueBased;

/// Returned once when creating an [ApplicationPrincipal], carrying the one-time plaintext client
/// secret and webhook signing secret (only their hashes are persisted).
@ValueBased
public record IssuedApplicationIdentity(
    ApplicationPrincipal principal,
    String plainClientSecret,
    String plainWebhookSecret) {}
