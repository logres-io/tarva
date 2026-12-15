package dev.tarva.database;

import dev.tarva.ValueBased;

@ValueBased
record StrictBodyPost(long id, String body) {}
