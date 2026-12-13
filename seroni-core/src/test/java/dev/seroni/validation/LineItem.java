package dev.seroni.validation;

import dev.seroni.ValueBased;

/// The item of a list of nested inputs.
@ValueBased
@Input
public record LineItem(String sku, int quantity) {}
