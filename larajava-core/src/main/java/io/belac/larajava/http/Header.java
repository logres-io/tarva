package io.belac.larajava.http;

import io.belac.larajava.ValueBased;

/// One header line.
@ValueBased
public record Header(String name, String value) {}
