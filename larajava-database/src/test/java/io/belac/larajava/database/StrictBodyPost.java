package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

@ValueBased
record StrictBodyPost(long id, String body) {}
