package dev.seroni.identity;

import dev.seroni.ValueBased;

/// Returned once when rotating an [ApplicationPrincipal]'s client secret. The replaced secret
/// remains accepted until `revokePreviousSecret` is called.
@ValueBased
public record RotatedClientSecret(
    ApplicationPrincipal principal,
    String plainClientSecret) {}
