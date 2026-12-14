package dev.seroni.database.model;

import dev.seroni.ValueBased;

@ValueBased
public record SecretSettings(String region, boolean mfaEnabled) {}
