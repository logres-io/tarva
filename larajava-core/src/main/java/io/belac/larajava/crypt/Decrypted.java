package io.belac.larajava.crypt;

import io.belac.larajava.ValueBased;

/// A decrypted string paired with whether a key from `APP_PREVIOUS_KEYS` decrypted it.
@ValueBased
public record Decrypted(String value, boolean usesPreviousKey) {}
