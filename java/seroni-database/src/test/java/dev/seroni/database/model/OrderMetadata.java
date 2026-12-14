package dev.seroni.database.model;

import dev.seroni.ValueBased;

@ValueBased
public record OrderMetadata(String tier, boolean priority) {}
