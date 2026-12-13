package dev.seroni.http;

import dev.seroni.ValueBased;

/// One header line.
@ValueBased
public record Header(String name, String value) {}
