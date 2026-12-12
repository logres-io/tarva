package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import java.util.Optional;

@ValueBased
record OptionalBodyPost(long id, Optional<String> body) {}
