package dev.tarva.http;

import dev.tarva.ValueBased;

/// One header line.
@ValueBased
public record Header(String name, String value) {}
