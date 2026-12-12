package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

@ValueBased
public record SecretSettings(String region, boolean mfaEnabled) {}
