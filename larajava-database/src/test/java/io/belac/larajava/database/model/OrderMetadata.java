package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

@ValueBased
public record OrderMetadata(String tier, boolean priority) {}
