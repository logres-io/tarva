package dev.tarva.database;

import dev.tarva.ValueBased;
import java.util.Optional;

@ValueBased
record OptionalBodyPost(long id, Optional<String> body) {}
