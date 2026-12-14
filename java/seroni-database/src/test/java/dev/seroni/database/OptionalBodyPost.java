package dev.seroni.database;

import dev.seroni.ValueBased;
import java.util.Optional;

@ValueBased
record OptionalBodyPost(long id, Optional<String> body) {}
