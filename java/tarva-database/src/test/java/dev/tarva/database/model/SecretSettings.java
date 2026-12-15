package dev.tarva.database.model;

import dev.tarva.ValueBased;

@ValueBased
public record SecretSettings(String region, boolean mfaEnabled) {}
