package dev.tarva.crypt;

import dev.tarva.ValueBased;

/// A decrypted string paired with whether a key from `APP_PREVIOUS_KEYS` decrypted it.
@ValueBased
public record Decrypted(String value, boolean usesPreviousKey) {}
