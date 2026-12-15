package dev.tarva.database.model;

import dev.tarva.ValueBased;

@ValueBased
public record OrderMetadata(String tier, boolean priority) {}
