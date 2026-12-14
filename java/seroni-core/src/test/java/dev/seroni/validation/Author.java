package dev.seroni.validation;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// A nested input: a plain record, not a form request.
@ValueBased
@Input
public record Author(String name, @Nullable String email) {}
