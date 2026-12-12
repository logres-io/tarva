package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;

/// The item of a list of nested inputs.
@ValueBased
@Input
public record LineItem(String sku, int quantity) {}
