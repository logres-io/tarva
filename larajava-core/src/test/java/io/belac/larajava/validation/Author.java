package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// A nested input: a plain record, not a form request.
@ValueBased
@Input
public record Author(String name, @Nullable String email) {}
