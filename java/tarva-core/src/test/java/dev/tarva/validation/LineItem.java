package dev.tarva.validation;

import dev.tarva.ValueBased;

/// The item of a list of nested inputs.
@ValueBased
@Input
public record LineItem(String sku, int quantity) {}
